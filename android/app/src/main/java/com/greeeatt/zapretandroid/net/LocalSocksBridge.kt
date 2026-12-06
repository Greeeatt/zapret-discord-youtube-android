package com.greeeatt.zapretandroid.net

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local SOCKS5 dispatcher used by hev-socks5-tunnel.
 *
 * TCP CONNECT requests are sent to upstream tpws (TCP stream tampering).
 * UDP ASSOCIATE requests are relayed directly with DatagramSocket. No remote
 * SOCKS server is configured and no root-only API is used.
 */
class LocalSocksBridge(
    private val protectTcpSocket: (Socket) -> Boolean,
    private val protectUdpSocket: (DatagramSocket) -> Boolean
) {
    private val running = AtomicBoolean(false)
    private val workers: ExecutorService = Executors.newCachedThreadPool()
    private val associations = ConcurrentHashMap.newKeySet<UdpAssociation>()
    private val tcpSockets = ConcurrentHashMap.newKeySet<Socket>()
    @Volatile private var listener: ServerSocket? = null

    fun start() {
        check(running.compareAndSet(false, true)) { "SOCKS bridge is already running" }
        val server = ServerSocket()
        try {
            server.reuseAddress = true
            server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), LISTEN_PORT), 64)
            listener = server
        } catch (error: Exception) {
            running.set(false)
            runCatching { server.close() }
            throw error
        }
        workers.execute {
            while (running.get()) {
                try {
                    val client = server.accept()
                    client.tcpNoDelay = true
                    tcpSockets += client
                    workers.execute {
                        try {
                            handleClient(client)
                        } finally {
                            tcpSockets.remove(client)
                            runCatching { client.close() }
                        }
                    }
                } catch (_: SocketTimeoutException) {
                } catch (e: Exception) {
                    if (running.get()) throw e
                }
            }
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { listener?.close() }
        listener = null
        tcpSockets.toList().forEach { runCatching { it.close() } }
        tcpSockets.clear()
        associations.toList().forEach { runCatching { it.close() } }
        associations.clear()
        workers.shutdownNow()
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            try {
                socket.soTimeout = 12_000
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = BufferedOutputStream(socket.getOutputStream())

                val version = input.readUnsignedByte()
                val methodsCount = input.readUnsignedByte()
                if (version != 5 || methodsCount < 1) return
                val methods = ByteArray(methodsCount)
                input.readFully(methods)
                if (methods.none { (it.toInt() and 0xff) == 0 }) {
                    output.write(byteArrayOf(5, 0xff.toByte()))
                    output.flush()
                    return
                }
                output.write(byteArrayOf(5, 0))
                output.flush()

                val request = readRequest(input)
                when (request.command) {
                    CMD_CONNECT -> handleTcpConnect(socket, input, output, request)
                    CMD_UDP_ASSOCIATE -> handleUdpAssociate(socket, input, output)
                    else -> {
                        writeReply(output, REP_COMMAND_NOT_SUPPORTED)
                        output.flush()
                    }
                }
            } catch (_: EOFException) {
            } catch (_: SocketTimeoutException) {
            } catch (_: Exception) {
            }
        }
    }

    private fun handleTcpConnect(
        client: Socket,
        clientInput: DataInputStream,
        clientOutput: BufferedOutputStream,
        request: SocksRequest
    ) {
        val upstream = Socket()
        tcpSockets += upstream
        try {
            upstream.tcpNoDelay = true
            upstream.soTimeout = 12_000
            check(protectTcpSocket(upstream)) { "Unable to protect local tpws socket from TUN routing" }
            upstream.connect(InetSocketAddress("127.0.0.1", TPWS_PORT), 8_000)

            val tpwsIn = DataInputStream(BufferedInputStream(upstream.getInputStream()))
            val tpwsOut = BufferedOutputStream(upstream.getOutputStream())
            tpwsOut.write(byteArrayOf(5, 1, 0))
            tpwsOut.flush()
            val handshakeVersion = tpwsIn.readUnsignedByte()
            val handshakeMethod = tpwsIn.readUnsignedByte()
            if (handshakeVersion != 5 || handshakeMethod != 0) {
                writeReply(clientOutput, REP_GENERAL_FAILURE)
                clientOutput.flush()
                return
            }

            tpwsOut.write(request.encoded)
            tpwsOut.flush()
            val reply = readReply(tpwsIn)
            clientOutput.write(reply)
            clientOutput.flush()

            if ((reply[1].toInt() and 0xff) != REP_SUCCEEDED) return

            client.soTimeout = 0
            upstream.soTimeout = 0
            relayTcp(client, upstream)
        } catch (_: Exception) {
            runCatching {
                writeReply(clientOutput, REP_HOST_UNREACHABLE)
                clientOutput.flush()
            }
        } finally {
            tcpSockets.remove(upstream)
            runCatching { upstream.close() }
        }
    }

    private fun relayTcp(left: Socket, right: Socket) {
        val done = CountDownLatch(2)
        val closed = AtomicBoolean(false)
        fun finish() {
            if (closed.compareAndSet(false, true)) {
                runCatching { left.close() }
                runCatching { right.close() }
            }
        }
        workers.execute {
            try {
                left.getInputStream().use { src ->
                    right.getOutputStream().use { dst ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val count = src.read(buffer)
                            if (count < 0) break
                            dst.write(buffer, 0, count)
                            dst.flush()
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                finish()
                done.countDown()
            }
        }
        workers.execute {
            try {
                right.getInputStream().use { src ->
                    left.getOutputStream().use { dst ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val count = src.read(buffer)
                            if (count < 0) break
                            dst.write(buffer, 0, count)
                            dst.flush()
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                finish()
                done.countDown()
            }
        }
        done.await()
    }

    private fun handleUdpAssociate(
        control: Socket,
        controlInput: DataInputStream,
        controlOutput: BufferedOutputStream
    ) {
        val association = UdpAssociation(
            protectUdpSocket = protectUdpSocket,
            isRunning = { running.get() }
        )
        associations += association
        try {
            association.start()
        } catch (error: Exception) {
            associations.remove(association)
            runCatching { association.close() }
            throw error
        }
        val bound = association.boundAddress
        controlOutput.write(
            byteArrayOf(
                5, REP_SUCCEEDED.toByte(), 0, 1,
                127, 0, 0, 1,
                ((bound.port ushr 8) and 0xff).toByte(),
                (bound.port and 0xff).toByte()
            )
        )
        controlOutput.flush()

        try {
            control.soTimeout = 5_000
            while (running.get() && !control.isClosed) {
                val value = controlInput.read()
                if (value < 0) break
            }
        } catch (_: SocketTimeoutException) {
            // Periodically check service state; the control TCP stays open while UDP is active.
            while (running.get() && !control.isClosed) {
                try {
                    if (controlInput.read() < 0) break
                } catch (_: SocketTimeoutException) {
                }
            }
        } finally {
            association.close()
            associations.remove(association)
        }
    }

    private data class SocksRequest(
        val command: Int,
        val encoded: ByteArray
    )

    private fun readRequest(input: DataInputStream): SocksRequest {
        val version = input.readUnsignedByte()
        val command = input.readUnsignedByte()
        val reserved = input.readUnsignedByte()
        val type = input.readUnsignedByte()
        require(version == 5 && reserved == 0)

        val address = when (type) {
            ATYP_IPV4 -> ByteArray(4).also(input::readFully)
            ATYP_IPV6 -> ByteArray(16).also(input::readFully)
            ATYP_DOMAIN -> {
                val length = input.readUnsignedByte()
                byteArrayOf(length.toByte()) + ByteArray(length).also(input::readFully)
            }
            else -> throw IllegalArgumentException("Unsupported SOCKS address type")
        }
        val port = ByteArray(2).also(input::readFully)
        return SocksRequest(command, byteArrayOf(5, command.toByte(), 0, type.toByte()) + address + port)
    }

    private fun readReply(input: DataInputStream): ByteArray {
        val header = ByteArray(4)
        input.readFully(header)
        require((header[0].toInt() and 0xff) == 5)
        val type = header[3].toInt() and 0xff
        val addressLength = when (type) {
            ATYP_IPV4 -> 4
            ATYP_IPV6 -> 16
            ATYP_DOMAIN -> input.readUnsignedByte()
            else -> throw IllegalArgumentException("Invalid SOCKS reply address")
        }
        val extra = ByteArray(addressLength + 2)
        input.readFully(extra)
        return header + if (type == ATYP_DOMAIN) byteArrayOf(addressLength.toByte()) + extra else extra
    }

    private fun writeReply(output: BufferedOutputStream, code: Int) {
        output.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
    }

    private inner class UdpAssociation(
        private val protectUdpSocket: (DatagramSocket) -> Boolean,
        private val isRunning: () -> Boolean
    ) : AutoCloseable {
        private val active = AtomicBoolean(false)
        private val clientEndpoint = java.util.concurrent.atomic.AtomicReference<InetSocketAddress?>()
        private var relay: DatagramSocket? = null
        private var outbound: DatagramSocket? = null
        private var receiverThread: Thread? = null
        private var senderThread: Thread? = null

        val boundAddress: InetSocketAddress
            get() = relay?.localSocketAddress as? InetSocketAddress
                ?: error("UDP relay socket is not open")

        fun start() {
            check(active.compareAndSet(false, true))
            val local = DatagramSocket(null)
            relay = local
            local.reuseAddress = true
            local.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
            val external = DatagramSocket()
            outbound = external
            check(protectUdpSocket(external)) { "Unable to protect UDP egress socket from TUN routing" }

            receiverThread = Thread({ readClientDatagrams(local, external) }, "zapret-socks-udp-in")
                .apply { isDaemon = true; start() }
            senderThread = Thread({ readRemoteDatagrams(local, external) }, "zapret-socks-udp-out")
                .apply { isDaemon = true; start() }
        }

        private fun readClientDatagrams(local: DatagramSocket, external: DatagramSocket) {
            val buffer = ByteArray(65_507)
            while (active.get() && isRunning()) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    local.receive(packet)
                    val endpoint = InetSocketAddress(packet.address, packet.port)
                    val known = clientEndpoint.get()
                    if (known == null) clientEndpoint.compareAndSet(null, endpoint)
                    if (clientEndpoint.get() != endpoint) continue

                    val parsed = parseUdpRequest(packet.data, packet.offset, packet.length) ?: continue
                    external.send(DatagramPacket(parsed.payload, parsed.payload.size, parsed.target))
                } catch (_: SocketTimeoutException) {
                } catch (_: Exception) {
                    if (active.get()) continue
                }
            }
        }

        private fun readRemoteDatagrams(local: DatagramSocket, external: DatagramSocket) {
            external.soTimeout = 1_000
            val buffer = ByteArray(65_507)
            while (active.get() && isRunning()) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    external.receive(packet)
                    val target = clientEndpoint.get() ?: continue
                    val response = encodeUdpResponse(packet.address, packet.port, packet.data, packet.offset, packet.length)
                    local.send(DatagramPacket(response, response.size, target))
                } catch (_: SocketTimeoutException) {
                } catch (_: Exception) {
                    if (active.get()) continue
                }
            }
        }

        private data class ParsedUdp(val target: InetSocketAddress, val payload: ByteArray)

        private fun parseUdpRequest(data: ByteArray, offset: Int, length: Int): ParsedUdp? {
            if (length < 10) return null
            var p = offset
            if (data[p].toInt() != 0 || data[p + 1].toInt() != 0) return null
            p += 2
            if (data[p++].toInt() != 0) return null // SOCKS UDP fragmentation is not implemented.
            val type = data[p++].toInt() and 0xff

            val address = when (type) {
                ATYP_IPV4 -> {
                    if (p + 4 > offset + length) return null
                    InetAddress.getByAddress(data.copyOfRange(p, p + 4)).also { p += 4 }
                }
                ATYP_IPV6 -> {
                    if (p + 16 > offset + length) return null
                    InetAddress.getByAddress(data.copyOfRange(p, p + 16)).also { p += 16 }
                }
                ATYP_DOMAIN -> {
                    if (p >= offset + length) return null
                    val size = data[p++].toInt() and 0xff
                    if (p + size > offset + length) return null
                    val host = String(data, p, size, Charsets.US_ASCII)
                    p += size
                    InetAddress.getAllByName(host).firstOrNull() ?: return null
                }
                else -> return null
            }

            if (p + 2 > offset + length) return null
            val port = ((data[p].toInt() and 0xff) shl 8) or (data[p + 1].toInt() and 0xff)
            p += 2
            if (port == 0 || p > offset + length) return null
            val payload = data.copyOfRange(p, offset + length)
            return ParsedUdp(InetSocketAddress(address, port), payload)
        }

        private fun encodeUdpResponse(
            address: InetAddress,
            port: Int,
            data: ByteArray,
            offset: Int,
            length: Int
        ): ByteArray {
            val rawAddress = address.address
            val type = if (rawAddress.size == 16) ATYP_IPV6 else ATYP_IPV4
            val header = ByteBuffer.allocate(4 + rawAddress.size + 2)
                .order(ByteOrder.BIG_ENDIAN)
                .put(0).put(0).put(0).put(type.toByte()).put(rawAddress)
                .putShort(port.toShort()).array()
            return header + data.copyOfRange(offset, offset + length)
        }

        override fun close() {
            if (!active.compareAndSet(true, false)) return
            runCatching { relay?.close() }
            runCatching { outbound?.close() }
            receiverThread?.interrupt()
            senderThread?.interrupt()
            relay = null
            outbound = null
        }
    }

    companion object {
        const val LISTEN_PORT = 1080
        const val TPWS_PORT = 1081
        private const val CMD_CONNECT = 1
        private const val CMD_UDP_ASSOCIATE = 3
        private const val REP_SUCCEEDED = 0
        private const val REP_GENERAL_FAILURE = 1
        private const val REP_COMMAND_NOT_SUPPORTED = 7
        private const val REP_HOST_UNREACHABLE = 4
        private const val ATYP_IPV4 = 1
        private const val ATYP_DOMAIN = 3
        private const val ATYP_IPV6 = 4
    }
}
