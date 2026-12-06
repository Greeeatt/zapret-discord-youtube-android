package com.greeeatt.zapretandroid.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.greeeatt.zapretandroid.MainActivity
import com.greeeatt.zapretandroid.R
import com.greeeatt.zapretandroid.core.AppSettings
import com.greeeatt.zapretandroid.core.AssetInstaller
import com.greeeatt.zapretandroid.core.CompiledStrategy
import com.greeeatt.zapretandroid.core.IpSetManager
import com.greeeatt.zapretandroid.core.LogStore
import com.greeeatt.zapretandroid.core.RuntimeState
import com.greeeatt.zapretandroid.core.StrategyCompiler
import com.greeeatt.zapretandroid.core.TpwsEngine
import com.greeeatt.zapretandroid.net.LocalSocksBridge
import hev.htproxy.TProxyService
import java.io.File
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ZapretVpnService : VpnService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private var tun: android.os.ParcelFileDescriptor? = null
    private var bridge: LocalSocksBridge? = null
    private var tpws: TpwsEngine? = null
    @Volatile private var running = false
    private var dataRoot: File? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                promoteToForeground("Останавливаю локальный TUN")
                executor.execute {
                    val detail = stopPipeline()
                    RuntimeState.save(this, "STOPPED", detail)
                    publishState("STOPPED", detail)
                    stopForegroundCompat()
                    stopSelf(startId)
                }
            }
            else -> {
                if (running || !busy.compareAndSet(false, true)) return START_NOT_STICKY
                promoteToForeground("Запускаю VPN-интерфейс Zapret")
                RuntimeState.save(this, "STARTING", "Создание локального TUN и TCP/UDP relay")
                publishState("STARTING", "Запуск")
                executor.execute {
                    try {
                        val (compiled, detail) = startPipeline()
                        running = true
                        RuntimeState.save(
                            this,
                            "RUNNING",
                            detail,
                            compiled.sourceFile,
                            compiled.compatibleProfiles,
                            compiled.unsupportedActions.size,
                            false
                        )
                        publishState("RUNNING", detail)
                        updateNotification("Zapret активен · без root")
                    } catch (error: Exception) {
                        val detail = error.message ?: error.javaClass.simpleName
                        LogStore.append(this, "Ошибка запуска VPN: $detail")
                        runCatching { stopPipeline() }
                        RuntimeState.save(this, "ERROR", detail)
                        publishState("ERROR", detail)
                        updateNotification("Zapret не запущен")
                        stopForegroundCompat()
                        stopSelf(startId)
                    } finally {
                        busy.set(false)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startPipeline(): Pair<CompiledStrategy, String> {
        val root = AssetInstaller.install(this)
        dataRoot = root
        val settings = AppSettings.load(this)
        IpSetManager.apply(root, settings.ipSetMode)

        val compiled = StrategyCompiler.compile(root, settings)
        require(compiled.canRun) {
            "В профиле ${compiled.sourceFile} не найдено TCP-действий, которые можно перенести в tpws без raw-пакетов. " +
                "Выберите профиль с multisplit/multidisorder или совместимым YouTube WS."
        }

        val tpwsEngine = TpwsEngine(this)
        tpwsEngine.start(root, compiled)
        tpws = tpwsEngine

        val socksBridge = LocalSocksBridge(
            protectTcpSocket = { socket -> protect(socket) },
            protectUdpSocket = { socket -> protect(socket) }
        )
        socksBridge.start()
        bridge = socksBridge

        val builder = Builder()
            .setSession("Zapret Android")
            .setMtu(1500)
            .addAddress("198.18.0.1", 15)
            .addAddress("fd00:198:18::1", 126)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .setBlocking(false)

        // Keep this application's UID outside its own VPN. Native Hev, tpws
        // and the SOCKS relay then open direct sockets and cannot loop into TUN.
        builder.addDisallowedApplication(packageName)
        addActiveDnsServers(builder)

        val descriptor = builder.establish()
            ?: error("Android не выдал TUN descriptor. Проверьте согласие VPN и конфликт другого VPN.")
        tun = descriptor

        val config = File(root, "hev/main.yml")
        config.parentFile?.mkdirs()
        config.writeText(
            """
            tunnel:
              name: tun0
              mtu: 1500
              ipv4: 198.18.0.1
              ipv6: 'fd00:198:18::1'
              icmp: 'reply'

            socks5:
              address: 127.0.0.1
              port: 1080
              udp: 'udp'

            misc:
              tcp-buffer-size: 65536
              udp-recv-buffer-size: 524288
              max-session-count: 2048
              connect-timeout: 10000
              tcp-read-write-timeout: 300000
              udp-read-write-timeout: 60000
              log-level: info
              log-file: ${File(root, "logs/hev.log").absolutePath}
            """.trimIndent()
        )

        val started = TProxyService.TProxyStartService(config.absolutePath, descriptor.fd)
        check(started) {
            "Не удалось создать поток TUN-to-SOCKS native engine."
        }
        // JNI marks the worker running before the native thread parses its
        // configuration and initializes lwIP. Give it time to fail fast,
        // then verify that the native event loop is still alive.
        Thread.sleep(500)
        check(TProxyService.TProxyIsRunning()) {
            val detail = File(root, "logs/hev.log")
                .takeIf { it.exists() }
                ?.readLines()
                ?.takeLast(40)
                ?.joinToString("\\n")
                .orEmpty()
            "TUN-to-SOCKS native engine завершился при инициализации. $detail"
        }

        LogStore.append(
            this,
            "TUN поднят; приложение исключено из VPN; локальный SOCKS5 TCP/UDP активен; tpws profile count=${compiled.compatibleProfiles}"
        )
        val detail = buildString {
            append("Работает без root. TCP stream-профилей из выбранного BAT: ${compiled.compatibleProfiles}. ")
            append("Отдельный YouTube WS stream-профиль: ${compiled.auxiliaryProfiles}. ")
            append("UDP/QUIC перенаправляется напрямую через локальный relay без raw fake. ")
            append("Неперенесённых типов действий: ${compiled.unsupportedActions.size}.")
        }
        return compiled to detail
    }

    private fun addActiveDnsServers(builder: Builder) {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork
        val servers = network?.let { connectivity.getLinkProperties(it)?.dnsServers }.orEmpty()
        val usable = servers.filterNot { it.isAnyLocalAddress || it.isLoopbackAddress }.distinct()
        val selected = if (usable.isNotEmpty()) usable else listOf(
            InetAddress.getByName("1.1.1.1"),
            InetAddress.getByName("1.0.0.1")
        )
        selected.forEach { builder.addDnsServer(it) }
    }

    private fun stopPipeline(): String {
        val details = mutableListOf<String>()
        running = false
        try {
            if (TProxyService.TProxyIsRunning()) {
                check(TProxyService.TProxyStopService()) { "Hev tunnel did not stop cleanly" }
                details += "TUN native остановлен"
            }
        } catch (e: Exception) {
            details += "Hev stop: ${e.message}"
        }

        tun?.let {
            runCatching { it.close() }
            tun = null
            details += "TUN descriptor закрыт"
        }
        bridge?.let {
            runCatching { it.stop() }
            bridge = null
            details += "SOCKS relay закрыт"
        }
        tpws?.let {
            runCatching { it.stop() }
            tpws = null
            details += "tpws остановлен"
        }

        dataRoot?.let {
            LogStore.append(this, "Остановка: ${details.joinToString("; ")}")
        }
        dataRoot = null
        return "Обработка остановлена. ${details.joinToString("; ")}"
    }

    private fun publishState(status: String, detail: String) {
        sendBroadcast(
            Intent(ACTION_STATE_CHANGED)
                .setPackage(packageName)
                .putExtra(EXTRA_STATUS, status)
                .putExtra(EXTRA_DETAIL, detail)
        )
    }

    private fun promoteToForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 2, Intent(this, ZapretVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_zapret)
            .setContentTitle("Zapret Android · без root")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(running || text.contains("Запускаю") || text.contains("Останавливаю"))
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Остановить", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Локальная обработка Zapret",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Статус локального VPN/TUN и сетевого движка"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onRevoke() {
        executor.execute {
            val detail = stopPipeline()
            RuntimeState.save(this, "STOPPED", "VPN разрешение отозвано. $detail")
            publishState("STOPPED", detail)
            stopForegroundCompat()
            stopSelf()
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        runCatching { stopPipeline() }
        executor.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = super.onBind(intent)

    companion object {
        const val ACTION_START = "com.greeeatt.zapretandroid.START_VPN"
        const val ACTION_STOP = "com.greeeatt.zapretandroid.STOP_VPN"
        const val ACTION_STATE_CHANGED = "com.greeeatt.zapretandroid.STATE_CHANGED"
        const val EXTRA_STATUS = "status"
        const val EXTRA_DETAIL = "detail"

        private const val CHANNEL_ID = "zapret_vpn_service"
        private const val NOTIFICATION_ID = 2108
    }
}
