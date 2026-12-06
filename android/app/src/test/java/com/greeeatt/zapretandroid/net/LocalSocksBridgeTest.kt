package com.greeeatt.zapretandroid.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class LocalSocksBridgeTest {
    @Test
    fun tcpRelayPreservesResponseAfterClientHalfCloses() {
        val upstreamServer = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), LocalSocksBridge.TPWS_PORT))
            soTimeout = 5_000
        }
        val serverRequest = CompletableFuture<ByteArray>()
        val serverThread = Thread {
            try {
                upstreamServer.accept().use { upstream ->
                    upstream.soTimeout = 5_000
                    val input = DataInputStream(upstream.getInputStream())
                    val output = upstream.getOutputStream()

                    assertArrayEquals(byteArrayOf(5, 1, 0), ByteArray(3).also(input::readFully))
                    output.write(byteArrayOf(5, 0))
                    output.flush()

                    val connectHeader = ByteArray(10).also(input::readFully)
                    assertArrayEquals(
                        byteArrayOf(5, 1, 0, 1, 127, 0, 0, 1, 1, -69),
                        connectHeader
                    )
                    output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 4, -46))
                    output.flush()

                    val payload = input.readBytes()
                    serverRequest.complete(payload)
                    output.write("response".toByteArray(Charsets.UTF_8))
                    output.flush()
                    upstream.shutdownOutput()
                }
            } catch (error: Throwable) {
                serverRequest.completeExceptionally(error)
            }
        }.apply { isDaemon = true; name = "mock-tpws-server" }

        val bridge = LocalSocksBridge(
            protectTcpSocket = { true },
            protectUdpSocket = { true }
        )
        try {
            serverThread.start()
            bridge.start()

            Socket().use { client ->
                client.soTimeout = 5_000
                client.connect(InetSocketAddress("127.0.0.1", LocalSocksBridge.LISTEN_PORT), 3_000)
                val input = DataInputStream(client.getInputStream())
                val output = client.getOutputStream()

                output.write(byteArrayOf(5, 1, 0))
                output.flush()
                assertArrayEquals(byteArrayOf(5, 0), ByteArray(2).also(input::readFully))

                output.write(byteArrayOf(5, 1, 0, 1, 127, 0, 0, 1, 1, -69))
                output.flush()
                assertArrayEquals(
                    byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 4, -46),
                    ByteArray(10).also(input::readFully)
                )

                output.write("request".toByteArray(Charsets.UTF_8))
                output.flush()
                client.shutdownOutput()

                assertEquals("response", String(input.readBytes(), Charsets.UTF_8))
            }

            assertEquals(
                "request",
                String(serverRequest.get(5, TimeUnit.SECONDS), Charsets.UTF_8)
            )
        } finally {
            bridge.stop()
            runCatching { upstreamServer.close() }
            runCatching { serverThread.join(2_000) }
        }
    }
}
