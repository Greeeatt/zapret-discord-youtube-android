package com.greeeatt.zapretandroid

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.greeeatt.zapretandroid.core.*
import com.greeeatt.zapretandroid.service.ZapretVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var engineState: MutableState<EngineState>
    private var receiverRegistered = false

    private val vpnPermission = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) startVpnService()
        else engineState.value = engineState.value.copy(
            status = "STOPPED",
            detail = "Разрешение Android VPN не предоставлено."
        )
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val status = intent?.getStringExtra(ZapretVpnService.EXTRA_STATUS) ?: return
            val detail = intent.getStringExtra(ZapretVpnService.EXTRA_DETAIL).orEmpty()
            engineState.value = engineState.value.copy(status = status, detail = detail)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engineState = mutableStateOf(RuntimeState.load(this))
        val isTv = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        setContent {
            val settings = remember { mutableStateOf(AppSettings.load(this)) }
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF9CD9B5),
                onPrimary = Color(0xFF092116),
                secondary = Color(0xFF9BB9D9),
                background = Color(0xFF101419),
                surface = Color(0xFF1A222A),
                surfaceVariant = Color(0xFF27323C),
                onSurface = Color(0xFFE7EEF3),
                onSurfaceVariant = Color(0xFFBCC7D0),
                error = Color(0xFFFF8B83)
            )) {
                ZapretScreen(
                    isTv = isTv,
                    settings = settings.value,
                    state = engineState.value,
                    onSettingsChange = {
                        settings.value = it
                        runCatching { AppSettings.save(this, it) }
                    },
                    onStart = { requestVpnPermission() },
                    onStop = { stopVpnService() },
                    onRefresh = { engineState.value = RuntimeState.load(this) }
                )
            }
        }
    }

    private fun requestVpnPermission() {
        val intent = VpnService.prepare(this)
        if (intent != null) vpnPermission.launch(intent) else startVpnService()
    }

    private fun startVpnService() {
        val intent = Intent(this, ZapretVpnService::class.java).setAction(ZapretVpnService.ACTION_START)
        ContextCompat.startForegroundService(this, intent)
        engineState.value = engineState.value.copy(status = "STARTING", detail = "Запускаю локальный TUN…")
    }

    private fun stopVpnService() {
        val intent = Intent(this, ZapretVpnService::class.java).setAction(ZapretVpnService.ACTION_STOP)
        ContextCompat.startForegroundService(this, intent)
        engineState.value = engineState.value.copy(status = "STOPPING", detail = "Остановка VPN/TUN…")
    }

    override fun onStart() {
        super.onStart()
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                stateReceiver,
                IntentFilter(ZapretVpnService.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        engineState.value = RuntimeState.load(this)
    }

    override fun onStop() {
        if (receiverRegistered) {
            unregisterReceiver(stateReceiver)
            receiverRegistered = false
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (::engineState.isInitialized) engineState.value = RuntimeState.load(this)
    }
}

@Composable
private fun ZapretScreen(
    isTv: Boolean,
    settings: AppSettings,
    state: EngineState,
    onSettingsChange: (AppSettings) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRefresh: () -> Unit
) {
    var page by remember { mutableStateOf("home") }
    var message by remember { mutableStateOf("") }
    var root by remember { mutableStateOf<File?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(enabled = page != "home") { page = "home" }

    LaunchedEffect(context) {
        root = withContext(Dispatchers.IO) { AssetInstaller.install(context) }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(if (isTv) 34.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (isTv) 20.dp else 12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("ZAPRET", fontSize = if (isTv) 36.sp else 27.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text(
                        if (isTv) "Android TV · без root · локальный TUN" else "Android · без root · локальный TUN",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = if (isTv) 17.sp else 12.sp
                    )
                }
                Text("0.2.0", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val tabs = listOf(
                    "home" to "Главная", "strategies" to "Стратегии", "settings" to "Настройки",
                    "fakes" to "Fake-файлы", "compat" to "Совместимость", "logs" to "Журнал",
                    "diagnostics" to "Диагностика"
                )
                tabs.forEach { (id, label) ->
                    if (page == id) Button(onClick = { page = id }) {
                        Text(label, fontSize = if (isTv) 16.sp else 12.sp)
                    } else OutlinedButton(onClick = { page = id }) {
                        Text(label, fontSize = if (isTv) 16.sp else 12.sp)
                    }
                }
            }

            if (message.isNotBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(message, Modifier.fillMaxWidth().padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            when (page) {
                "strategies" -> StrategiesScreen(isTv, root, settings) { file ->
                    onSettingsChange(settings.copy(strategyFile = file))
                    message = "Выбран исходный профиль " + StrategyCatalog.find(file).title
                }
                "settings" -> SettingsScreen(
                    isTv, settings, root, onSettingsChange,
                    onMessage = { message = it },
                    onUpdateIpSet = {
                        if (root == null) message = "Исходные файлы ещё загружаются."
                        else {
                            message = "Загружаю IPSet…"
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { IpSetUpdater.update(root!!) }
                                }
                                message = result.fold({ it }, { "Ошибка: " + (it.message ?: "загрузка не удалась") })
                            }
                        }
                    }
                )
                "fakes" -> FakeFilesScreen(isTv, root) { message = it }
                "compat" -> CompatibilityScreen(isTv)
                "logs" -> LogsScreen(isTv, root)
                "diagnostics" -> DiagnosticsScreen(isTv, root, onRefresh)
                else -> HomeScreen(
                    isTv, settings, state, root, onStart, onStop,
                    onOpenStrategies = { page = "strategies" },
                    onOpenSettings = { page = "settings" },
                    onOpenDiagnostics = { page = "diagnostics" }
                )
            }

            Text(
                "Без root доступен TCP stream-поднабор стратегий. Raw fake-пакеты, произвольные seq/ack/IP ID, IP-фрагментация и точный UDP fake не реализуются через публичный Android VPN API.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = if (isTv) 15.sp else 11.sp
            )
        }
    }
}

@Composable
private fun HomeScreen(
    isTv: Boolean,
    settings: AppSettings,
    state: EngineState,
    root: File?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenStrategies: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    val selected = StrategyCatalog.find(settings.strategyFile)
    val compiled = remember(root, settings) {
        root?.let { runCatching { StrategyCompiler.compile(it, settings) }.getOrNull() }
    }

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(
            Modifier.fillMaxWidth().padding(if (isTv) 28.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(if (isTv) 12.dp else 8.dp)
        ) {
            Text("Состояние", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                statusLabel(state.status),
                fontSize = if (isTv) 32.sp else 25.sp,
                fontWeight = FontWeight.Bold,
                color = when (state.status) {
                    "RUNNING" -> MaterialTheme.colorScheme.primary
                    "ERROR" -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                }
            )
            Text(state.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = if (isTv) 17.sp else 13.sp)
            Text("Профиль: " + selected.title, fontWeight = FontWeight.SemiBold, fontSize = if (isTv) 23.sp else 18.sp)
            Text(selected.fileName, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Text(
                compiled?.let {
                    "TCP-профилей из выбранного BAT: " + it.compatibleProfiles +
                        "; отдельный YouTube WS-профиль: " + it.auxiliaryProfiles +
                        "; перенесённых действий: " + it.translatedActions +
                        "; несовместимых типов: " + it.unsupportedActions.size
                } ?: "Загрузка исходных конфигураций…",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = if (isTv) 16.sp else 12.sp
            )
        }
    }

    FocusButton(
        if (state.status == "RUNNING") "ОСТАНОВИТЬ ZAPRET" else "ЗАПУСТИТЬ ZAPRET",
        if (state.status == "RUNNING") onStop else onStart,
        isTv,
        emphasized = true,
        modifier = Modifier.fillMaxWidth(),
        enabled = state.status != "STARTING" && state.status != "STOPPING" && root != null
    )

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FocusButton("Стратегии", onOpenStrategies, isTv, Modifier.weight(1f))
        FocusButton("Настройки", onOpenSettings, isTv, Modifier.weight(1f))
        FocusButton("Диагностика", onOpenDiagnostics, isTv, Modifier.weight(1f))
    }

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(if (isTv) 22.dp else 15.dp)) {
            Text("Подключение", fontWeight = FontWeight.SemiBold, fontSize = if (isTv) 21.sp else 16.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "Перехват: Android VpnService / TUN\n" +
                    "TCP: Hev TUN stack → локальный SOCKS5 → tpws\n" +
                    "DNS: локальный Hev MapDNS сохраняет доменные имена для hostlist\n" +
                    "UDP/QUIC: прямой relay без raw fake\n" +
                    "Внешний VPN-сервер: не используется\nRoot: не требуется",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = if (isTv) 16.sp else 12.sp
            )
        }
    }
}

@Composable
private fun StrategiesScreen(
    isTv: Boolean,
    root: File?,
    settings: AppSettings,
    onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(
            "Оригинальные стратегии",
            "24 исходных BAT-профиля сохранены. Метка показывает наличие TCP-потокового аналога, а не полную эквивалентность."
        )
        if (root == null) {
            Text("Подготавливаю оригинальные файлы…")
        } else {
            StrategyCatalog.all.forEach { item ->
                val candidate = remember(root, item.fileName, settings) {
                    runCatching {
                        StrategyCompiler.compile(root, settings.copy(strategyFile = item.fileName))
                    }.getOrNull()
                }
                val compatible = (candidate?.compatibleProfiles ?: 0) > 0
                val wsOnly = (candidate?.auxiliaryProfiles ?: 0) > 0 && !compatible
                Card(
                    border = if (settings.strategyFile == item.fileName)
                        BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                    colors = CardDefaults.cardColors(
                        containerColor = if (settings.strategyFile == item.fileName)
                            MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(Modifier.fillMaxWidth().padding(if (isTv) 18.dp else 13.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.title, fontWeight = FontWeight.SemiBold, fontSize = if (isTv) 20.sp else 16.sp)
                                Text(item.fileName, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                            }
                            Text(
                                when {
                                    compatible -> "TCP · частично"
                                    wsOnly -> "Только YouTube WS"
                                    else -> "Raw-only / нет переноса"
                                },
                                color = if (compatible || wsOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                fontSize = if (isTv) 14.sp else 10.sp
                            )
                        }
                        if (candidate != null && candidate.unsupportedActions.isNotEmpty()) {
                            Text(
                                "Не поддерживаются: " + candidate.unsupportedActions.distinct().take(3).joinToString(", "),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = if (isTv) 14.sp else 10.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FocusButton(
                            if (settings.strategyFile == item.fileName) "Выбрана" else "Выбрать",
                            { onSelect(item.fileName) },
                            isTv,
                            emphasized = settings.strategyFile == item.fileName
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    isTv: Boolean,
    settings: AppSettings,
    root: File?,
    onChange: (AppSettings) -> Unit,
    onMessage: (String) -> Unit,
    onUpdateIpSet: () -> Unit
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionTitle("Настройки", "Названия и исходные значения переключателей сохранены по service.bat.")
        SettingSelector(
            isTv, "Game Filter",
            settings.gameFilterMode,
            listOf("disabled", "all", "tcp", "udp"),
            listOf("Отключён", "TCP + UDP", "TCP", "UDP")
        ) { onChange(settings.copy(gameFilterMode = it)) }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = settings.gameTcpPorts,
                onValueChange = { onChange(settings.copy(gameTcpPorts = it)) },
                modifier = Modifier.weight(1f),
                label = { Text("Game TCP ports") },
                singleLine = true
            )
            OutlinedTextField(
                value = settings.gameUdpPorts,
                onValueChange = { onChange(settings.copy(gameUdpPorts = it)) },
                modifier = Modifier.weight(1f),
                label = { Text("Game UDP ports") },
                singleLine = true
            )
        }

        SettingSelector(
            isTv, "IPSet Filter",
            settings.ipSetMode,
            listOf("none", "loaded", "any"),
            listOf("None", "Loaded", "Any")
        ) { onChange(settings.copy(ipSetMode = it)) }

        SettingSelector(
            isTv, "YouTube WS",
            settings.youtubeWsMode,
            listOf("disabled", "ws-fake", "ws-disorder", "ws-disorder2"),
            listOf("Disabled", "WS Fake", "WS Disorder", "WS Disorder 2")
        ) { onChange(settings.copy(youtubeWsMode = it)) }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FocusButton(
                "Сохранить",
                {
                    runCatching { AppSettings.save(context, settings) }
                        .onSuccess { onMessage("Настройки сохранены.") }
                        .onFailure { onMessage(it.message ?: "Ошибка проверки настроек") }
                },
                isTv,
                Modifier.weight(1f)
            )
            FocusButton("Обновить IPSet", onUpdateIpSet, isTv, Modifier.weight(1f), enabled = root != null)
        }

        Text(
            "IPSet None/Loaded/Any изменяет оригинальный ipset-all.txt и сохраняет резервную копию. Game Filter сохраняет все порты, но в безroot stream engine действует только TCP-фильтр; UDP остаётся транспортом без DPI fake.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = if (isTv) 15.sp else 11.sp
        )
        Text(
            "YouTube WS сохраняет все 4 оригинальных режима. WS Fake переносится только частью multidisorder; fake blob, wssize и bad seq/ack не воспроизводятся без raw-пакетов.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = if (isTv) 15.sp else 11.sp
        )
    }
}

@Composable
private fun FakeFilesScreen(isTv: Boolean, root: File?, onMessage: (String) -> Unit) {
    val files = remember(root) { root?.let { AssetInstaller.availableFakeFiles(it) }.orEmpty() }
    var discordFake by remember(files) { mutableStateOf(files.firstOrNull().orEmpty()) }
    var gameFake by remember(files) { mutableStateOf(files.firstOrNull().orEmpty()) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("Оригинальные fake-файлы", "Файлы .bin сохранены и могут быть заменены локально.")
        if (files.isEmpty()) {
            Text("В исходных ресурсах не найдено .bin-файлов.")
        } else {
            FakeSelector("Discord UDP", discordFake, files, isTv) { discordFake = it }
            FocusButton("Заменить ACTIVE_DISCORD_UDP.bin", {
                runCatching { AssetInstaller.replaceActiveFake(root!!, "ACTIVE_DISCORD_UDP.bin", discordFake) }
                    .onSuccess { onMessage("ACTIVE_DISCORD_UDP.bin заменён. В текущем безroot backend файл raw fake не используется.") }
                    .onFailure { onMessage(it.message ?: "Ошибка замены файла") }
            }, isTv)
            FakeSelector("Game Filter UDP", gameFake, files, isTv) { gameFake = it }
            FocusButton("Заменить ACTIVE_GAME_UDP.bin", {
                runCatching { AssetInstaller.replaceActiveFake(root!!, "ACTIVE_GAME_UDP.bin", gameFake) }
                    .onSuccess { onMessage("ACTIVE_GAME_UDP.bin заменён. В текущем безroot backend файл raw fake не используется.") }
                    .onFailure { onMessage(it.message ?: "Ошибка замены файла") }
            }, isTv)
        }
        Text(
            "Замена копирует исходные байты без перекодирования. Это сохраняет оригинальные файлы для сравнения и совместимого backend, но не означает, что raw fake-пакеты выполняются через Android TUN.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = if (isTv) 15.sp else 11.sp
        )
    }
}

@Composable
private fun FakeSelector(
    title: String,
    selected: String,
    options: List<String>,
    isTv: Boolean,
    onSelect: (String) -> Unit
) {
    val index = options.indexOf(selected).coerceAtLeast(0)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FocusButton("‹", { onSelect(options[(index - 1 + options.size) % options.size]) }, isTv)
            Text(selected, Modifier.weight(1f), fontSize = if (isTv) 16.sp else 12.sp)
            FocusButton("›", { onSelect(options[(index + 1) % options.size]) }, isTv)
        }
    }
}

@Composable
private fun CompatibilityScreen(isTv: Boolean) {
    val rows = listOf(
        "TCP split / multisplit" to "Частично: tpws --split-pos",
        "TCP disorder / multidisorder" to "Частично: tpws --disorder; границы сегментов не гарантированы",
        "Fake TCP с bad seq/ack" to "Невозможно: нужен raw packet egress",
        "Изменение IP ID / TCP flags" to "Невозможно: TUN API не отправляет произвольные L3 пакеты",
        "seqovl / seqovl_pattern" to "Невозможно точно: нужен контроль TCP sequence space",
        "Raw IP fragmentation" to "Невозможно точно: нужен raw socket / packet injection",
        "UDP transport / QUIC" to "Переносится как UDP relay; оригинальные fake не выполняются",
        "UDP fake payload" to "Неэквивалентно: нет raw UDP/IP header controls",
        "HTTP Host / TLS SNI hostlists" to "Частично: tpws stream filters",
        "IPSet для TCP" to "Фильтр tpws при корректном списке",
        "Hosts системного Android" to "Нет записи без root; списки приложения доступны",
        "WinDivert / NFQUEUE" to "Не используются в безroot архитектуре"
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("Матрица совместимости", "Безroot-перенос использует публичные механизмы Android. Статус относится к типу обработки, а не к успешной сетевой проверке.")
        rows.forEach { (name, status) ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(if (isTv) 16.dp else 12.dp)) {
                    Text(name, fontWeight = FontWeight.SemiBold, fontSize = if (isTv) 17.sp else 14.sp)
                    Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = if (isTv) 15.sp else 11.sp)
                }
            }
        }
    }
}

@Composable
private fun LogsScreen(isTv: Boolean, root: File?) {
    val context = LocalContext.current
    var appLog by remember { mutableStateOf("") }
    var tpwsLog by remember { mutableStateOf("") }
    var hevLog by remember { mutableStateOf("") }

    fun refresh() {
        appLog = LogStore.read(context)
        tpwsLog = root?.let { File(it, "logs/tpws.log").takeIf(File::exists)?.readLines()?.takeLast(250)?.joinToString("\n") }
            ?: "Лог tpws отсутствует."
        hevLog = root?.let { File(it, "logs/hev.log").takeIf(File::exists)?.readLines()?.takeLast(250)?.joinToString("\n") }
            ?: "Лог Hev отсутствует."
    }
    LaunchedEffect(root) { refresh() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("Журнал", "События приложения и сообщения сетевого движка.")
        FocusButton("Обновить журналы", { refresh() }, isTv)
        Text("Приложение", fontWeight = FontWeight.Bold)
        LogPanel(appLog, isTv)
        Text("tpws", fontWeight = FontWeight.Bold)
        LogPanel(tpwsLog, isTv)
        Text("Hev TUN-to-SOCKS", fontWeight = FontWeight.Bold)
        LogPanel(hevLog, isTv)
    }
}

@Composable
private fun DiagnosticsScreen(isTv: Boolean, root: File?, onRefresh: () -> Unit) {
    val context = LocalContext.current
    val tpws = File(context.applicationInfo.nativeLibraryDir, "libtpws.so")
    val hev = File(context.applicationInfo.nativeLibraryDir, "libhev-socks5-tunnel.so")
    val needsConsent = VpnService.prepare(context) != null
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("Диагностика без root", "Проверка разрешения VPN, ABI, нативных библиотек и ресурсов.")
        DiagnosticRow("Android", Build.VERSION.RELEASE, isTv)
        DiagnosticRow("API", Build.VERSION.SDK_INT.toString(), isTv)
        DiagnosticRow("ABI", Build.SUPPORTED_ABIS.joinToString(), isTv)
        DiagnosticRow("VPN permission", if (needsConsent) "не выдано" else "выдано", isTv)
        DiagnosticRow("tpws", if (tpws.isFile) "найден (" + tpws.length() + " bytes)" else "не найден", isTv)
        DiagnosticRow("Hev TUN engine", if (hev.isFile) "найден (" + hev.length() + " bytes)" else "не найден", isTv)
        DiagnosticRow("Исходные файлы", if (root?.exists() == true) "размещены" else "не подготовлены", isTv)
        FocusButton("Обновить статус", onRefresh, isTv)
        Text(
            "Проверка не требует root и не меняет системные настройки. Она не доказывает, что конкретный DPI пропускает соединение: для этого нужны реальные сетевые тесты по каждому профилю.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = if (isTv) 15.sp else 11.sp
        )
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String, isTv: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = if (isTv) 17.sp else 13.sp)
        Text(value, Modifier.weight(1.4f), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = if (isTv) 16.sp else 12.sp)
    }
}

@Composable
private fun SettingSelector(
    isTv: Boolean,
    title: String,
    selected: String,
    values: List<String>,
    labels: List<String>,
    onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = if (isTv) 20.sp else 15.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            values.forEachIndexed { index, value ->
                FocusButton(labels[index], { onSelect(value) }, isTv, emphasized = value == selected)
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
    }
}

@Composable
private fun LogPanel(value: String, isTv: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF090D11))) {
        SelectionContainer {
            Text(
                value.ifBlank { "Журнал пуст." },
                Modifier.fillMaxWidth().padding(12.dp),
                color = Color(0xFFB7D6C1),
                fontSize = if (isTv) 14.sp else 10.sp
            )
        }
    }
}

@Composable
private fun FocusButton(
    label: String,
    onClick: () -> Unit,
    isTv: Boolean,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    enabled: Boolean = true
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val focusModifier = modifier.onFocusChanged { focused = it.isFocused }
        .then(
            if (focused) Modifier.border(BorderStroke(3.dp, MaterialTheme.colorScheme.secondary), shape)
            else Modifier
        )
    Button(
        onClick = onClick,
        modifier = focusModifier,
        enabled = enabled,
        shape = shape,
        colors = if (emphasized) ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) else ButtonDefaults.buttonColors()
    ) {
        Text(
            label,
            fontSize = if (isTv) 17.sp else 13.sp,
            fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun statusLabel(status: String): String = when (status) {
    "RUNNING" -> "Работает"
    "STARTING" -> "Запуск…"
    "STOPPING" -> "Остановка…"
    "ERROR" -> "Ошибка"
    else -> "Остановлен"
}
