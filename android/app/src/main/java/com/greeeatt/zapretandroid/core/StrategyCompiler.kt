package com.greeeatt.zapretandroid.core

import java.io.File

data class CompiledStrategy(
    val arguments: List<String>,
    val compatibleProfiles: Int,
    val translatedActions: Int,
    val unsupportedActions: List<String>,
    val sourceFile: String,
    val auxiliaryProfiles: Int = 0
) {
    val canRun: Boolean get() = compatibleProfiles > 0 || auxiliaryProfiles > 0
}

object StrategyCompiler {
    private data class PortRange(val first: Int, val last: Int) {
        init { require(first in 1..65535 && last in first..65535) }
    }

    private data class Profile(
        val options: MutableList<String> = mutableListOf(),
        val splitPositions: MutableSet<String> = linkedSetOf(),
        val l7: MutableSet<String> = linkedSetOf(),
        var tcpRanges: List<PortRange>? = null,
        var anyProtocol: Boolean = false,
        var disorder: Boolean = false,
        var hasCompatibleAction: Boolean = false
    )

    fun compile(root: File, settings: AppSettings): CompiledStrategy {
        val spec = StrategyCatalog.find(settings.strategyFile)
        val file = File(root, spec.fileName)
        require(file.isFile) { "Не найден оригинальный BAT-файл ${spec.fileName}" }
        return compileSource(file.readText(Charsets.UTF_8), root, settings)
    }

    fun compileSource(source: String, root: File, settings: AppSettings): CompiledStrategy {
        require(settings.gameFilterMode in setOf("disabled", "all", "tcp", "udp"))
        require(AppSettings.validPortExpression(settings.gameTcpPorts))
        require(AppSettings.validPortExpression(settings.gameUdpPorts))
        require(settings.ipSetMode in setOf("none", "loaded", "any"))
        require(settings.youtubeWsMode in setOf("disabled", "ws-fake", "ws-disorder", "ws-disorder2"))

        val tokens = tokenize(commandTail(source))
        val unsupported = linkedSetOf<String>()
        val commonExcludes = linkedSetOf<String>()
        val profiles = mutableListOf<Profile>()
        val wfToken = tokens.firstOrNull { it.startsWith("--wf-tcp-out=", true) }
            ?: error("В исходном BAT отсутствует --wf-tcp-out")
        val wfExpression = wfToken.substringAfter("=")
            .replace("%GameFilterTCP%", settings.effectiveTcpPorts())
            .replace("%GameFilterTCPRange%", settings.effectiveTcpPorts())
        val globalTcpRanges = parsePortRanges(wfExpression)
            ?: error("Не удалось безопасно разобрать оригинальный TCP WinDivert filter: $wfExpression")

        var profile = Profile()
        var translatedActions = 0

        fun finishProfile() {
            if (profile.hasCompatibleAction && profile.splitPositions.isNotEmpty()) {
                val local = profile.tcpRanges ?: listOf(PortRange(1, 65535))
                val effective = intersect(local, globalTcpRanges)
                if (effective.isEmpty()) {
                    unsupported += "TCP profile has no ports left after the original WinDivert filter intersection"
                } else {
                    profile.tcpRanges = effective
                    profiles += profile
                }
            }
            profile = Profile()
        }

        for (token in tokens) {
            when {
                token == "--new" -> finishProfile()
                token.startsWith("--wf-", ignoreCase = true) -> Unit
                token == "%YoutubeWSOptions%" || token == "%YoutubeWSProfile%" -> Unit
                token.startsWith("--lua-init=") -> Unit
                token.startsWith("--name=") -> Unit
                token.startsWith("--template=") || token.startsWith("--import=") -> {
                    // Repository BAT templates share exclusion lists; those are expanded as common excludes.
                }
                token.startsWith("--hostlist-exclude=") ||
                    token.startsWith("--ipset-exclude=") -> {
                    commonExcludes += expandPath(token, root)
                }
                token.startsWith("--filter-tcp=") -> {
                    val rawValue = token.substringAfter("=")
                        .replace("%GameFilterTCP%", settings.effectiveTcpPorts())
                    val ranges = parsePortRanges(rawValue)
                    if (ranges == null) {
                        unsupported += "Небезопасный/неподдерживаемый TCP port filter: $rawValue"
                    } else {
                        val previous = profile.tcpRanges ?: listOf(PortRange(1, 65535))
                        profile.tcpRanges = intersect(previous, ranges)
                    }
                }
                token.startsWith("--filter-udp=") -> {
                    unsupported += "UDP packet strategy filter (${token.substringAfter("=")})"
                }
                token.startsWith("--filter-l7=") -> {
                    addL7Filters(token.substringAfter("="), profile, unsupported)
                }
                token.startsWith("--payload=") -> {
                    val value = token.substringAfter("=")
                    if (value == "all" || value == "unknown") {
                        profile.anyProtocol = true
                    } else {
                        value.split(",").map { it.trim() }.forEach { item ->
                            when (item) {
                                "tls_client_hello", "tls" -> profile.l7 += "tls"
                                "http_req", "http" -> profile.l7 += "http"
                                "quic_initial", "discord_ip_discovery", "stun" ->
                                    unsupported += "UDP/L7 payload matching ($item)"
                                "" -> Unit
                                else -> unsupported += "Неизвестный payload filter ($item)"
                            }
                        }
                    }
                }
                token.startsWith("--lua-desync=") -> {
                    val action = token.substringAfter("=")
                    when {
                        action.startsWith("multisplit:") -> {
                            val position = actionPart(action, "pos")
                            if (position.isNullOrBlank()) {
                                unsupported += "multisplit без параметра pos"
                            } else {
                                profile.splitPositions += position
                                profile.hasCompatibleAction = true
                                translatedActions++
                                if (action.contains("seqovl")) unsupported += "seqovl/seqovl_pattern"
                                if (action.contains("ip_id=")) unsupported += "изменение IP ID"
                            }
                        }
                        action.startsWith("multidisorder:") -> {
                            val position = actionPart(action, "pos")
                            if (position.isNullOrBlank()) {
                                unsupported += "multidisorder без параметра pos"
                            } else {
                                profile.splitPositions += position
                                profile.hasCompatibleAction = true
                                profile.disorder = true
                                translatedActions++
                                if (action.contains("ip_id=")) unsupported += "изменение IP ID"
                            }
                        }
                        action.startsWith("fakedsplit:") -> {
                            val position = actionPart(action, "pos")
                            if (position.isNullOrBlank()) {
                                unsupported += "fakedsplit без параметра pos"
                            } else {
                                profile.splitPositions += position
                                profile.hasCompatibleAction = true
                                translatedActions++
                                unsupported += "fake packet component in fakedsplit"
                                if (action.contains("seqovl")) unsupported += "seqovl/seqovl_pattern"
                            }
                        }
                        action.startsWith("fake:") -> unsupported += "fake raw-пакеты"
                        action.startsWith("send:") -> unsupported += "raw send/repeats"
                        action.startsWith("hostfakesplit:") -> unsupported += "hostfakesplit"
                        action.startsWith("udplen:") -> unsupported += "изменение UDP/IP длины"
                        action.startsWith("syndata:") -> unsupported += "TCP synthetic data packet"
                        action.startsWith("quic_upgrade:") -> unsupported += "QUIC upgrade / UDP packet action"
                        action.startsWith("wssize") -> unsupported += "wssize compensation/retry"
                        else -> unsupported += "Lua-действие ${action.substringBefore(':')}"
                    }
                }
                token.startsWith("--hostlist=") ||
                    token.startsWith("--hostlist-domains=") ||
                    token.startsWith("--ipset=") ||
                    token.startsWith("--ipset-ip=") ||
                    token.startsWith("--filter-l3=") -> {
                    profile.options += expandPath(token, root)
                }
                token.startsWith("--out-range=") -> unsupported += "packet-number range/out-range"
                token.startsWith("--in-range=") -> unsupported += "packet-number range/in-range"
                token.startsWith("--blob=") -> unsupported += "raw fake blob"
                token.startsWith("--ipcache-hostname=") -> Unit
                token.startsWith("--ipcache-lifetime=") -> unsupported += "Zapret2 IP cache lifetime"
                token.startsWith("--hostlist-auto=") -> unsupported += "automatic hostlist learning"
                token.startsWith("--") -> unsupported += "неизвестный параметр $token"
            }
        }
        finishProfile()

        val result = mutableListOf(
            "--socks",
            "--bind-addr=127.0.0.1",
            "--port=1081",
            "--debug=1"
        )

        for (item in profiles) {
            result += "--new"
            result += commonExcludes
            result += item.options.distinct()
            result += "--filter-tcp=${formatPortRanges(item.tcpRanges ?: emptyList())}"
            if (item.anyProtocol) {
                result += "--split-any-protocol"
            } else if (item.l7.isNotEmpty()) {
                result += "--filter-l7=${item.l7.joinToString(",")}"
            }
            result += "--split-pos=${item.splitPositions.joinToString(",")}"
            if (item.disorder) {
                result += when {
                    item.l7 == setOf("tls") -> "--disorder=tls"
                    item.l7 == setOf("http") -> "--disorder=http"
                    else -> "--disorder"
                }
            }
        }

        when (settings.youtubeWsMode) {
            "disabled" -> Unit
            "ws-fake" -> {
                result += "--new"
                result += commonExcludes
                result += "--filter-tcp=443"
                result += "--hostlist-domains=googlevideo.com"
                result += "--filter-l7=tls"
                result += "--split-pos=1,midsld"
                result += "--disorder=tls"
                unsupported += "YouTube WS Fake: fake blob и bad seq/ack"
                unsupported += "YouTube WS wssize compensation/retry"
                translatedActions++
            }
            "ws-disorder" -> {
                result += "--new"
                result += commonExcludes
                result += "--filter-tcp=443"
                result += "--hostlist-domains=googlevideo.com"
                result += "--filter-l7=tls"
                result += "--split-pos=1,midsld-1"
                result += "--disorder=tls"
                unsupported += "YouTube WS wssize compensation/retry"
                translatedActions++
            }
            "ws-disorder2" -> {
                result += "--new"
                result += commonExcludes
                result += "--filter-tcp=443"
                result += "--hostlist-domains=googlevideo.com"
                result += "--filter-l7=tls"
                result += "--split-pos=1,sld+2,midsld+2,endhost-3"
                result += "--disorder=tls"
                unsupported += "YouTube WS wssize compensation/retry"
                translatedActions++
            }
        }

        return CompiledStrategy(
            arguments = result,
            compatibleProfiles = profiles.size,
            translatedActions = translatedActions,
            unsupportedActions = unsupported.toList(),
            sourceFile = StrategyCatalog.find(settings.strategyFile).fileName,
            auxiliaryProfiles = if (settings.youtubeWsMode == "disabled") 0 else 1
        )
    }

    private fun addL7Filters(value: String, profile: Profile, unsupported: MutableSet<String>) {
        value.split(",").map { it.trim() }.forEach { item ->
            when (item) {
                "http", "tls" -> profile.l7 += item
                "quic", "discord", "stun", "wireguard", "dht", "unknown" ->
                    unsupported += "L7 filter '$item' has no equivalent in TPWS TCP stream mode"
                "" -> Unit
                else -> unsupported += "Неизвестный L7 filter '$item'"
            }
        }
    }

    private fun parsePortRanges(expression: String): List<PortRange>? {
        val source = expression.replace(" ", "")
        if (source.isBlank() || source.length > 512 || source.startsWith("~")) return null
        val ranges = mutableListOf<PortRange>()
        for (part in source.split(",")) {
            if (part == "*") {
                ranges += PortRange(1, 65535)
                continue
            }
            val bounds = part.split("-")
            val first = bounds.firstOrNull()?.toIntOrNull() ?: return null
            val last = when (bounds.size) {
                1 -> first
                2 -> bounds[1].toIntOrNull() ?: return null
                else -> return null
            }
            if (first !in 1..65535 || last !in first..65535) return null
            ranges += PortRange(first, last)
        }
        return mergeRanges(ranges)
    }

    private fun intersect(left: List<PortRange>, right: List<PortRange>): List<PortRange> {
        val output = mutableListOf<PortRange>()
        for (a in left) {
            for (b in right) {
                val first = maxOf(a.first, b.first)
                val last = minOf(a.last, b.last)
                if (first <= last) output += PortRange(first, last)
            }
        }
        return mergeRanges(output)
    }

    private fun mergeRanges(items: List<PortRange>): List<PortRange> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.sortedWith(compareBy<PortRange> { it.first }.thenBy { it.last })
        val result = mutableListOf<PortRange>()
        var current = sorted.first()
        for (next in sorted.drop(1)) {
            if (next.first <= current.last + 1) {
                current = PortRange(current.first, maxOf(current.last, next.last))
            } else {
                result += current
                current = next
            }
        }
        result += current
        return result
    }

    private fun formatPortRanges(items: List<PortRange>): String =
        items.joinToString(",") { if (it.first == it.last) it.first.toString() else "${it.first}-${it.last}" }

    private fun actionPart(action: String, key: String): String? =
        action.split(":").drop(1).firstOrNull { it.startsWith("$key=") }?.substringAfter("=")

    private fun commandTail(source: String): String {
        val match = Regex("winws2\\.exe", RegexOption.IGNORE_CASE).find(source)
            ?: error("В исходном BAT не найден вызов winws2.exe")
        return source.substring(match.range.last + 1)
            .removePrefix("\\"")
            .replace("^", " ")
            .replace("\\r", " ")
            .replace("\\n", " ")
    }

    private fun tokenize(text: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        for (char in text) {
            when {
                char == '"' -> quoted = !quoted
                char.isWhitespace() && !quoted -> {
                    if (current.isNotEmpty()) {
                        tokens += current.toString()
                        current.setLength(0)
                    }
                }
                else -> current.append(char)
            }
        }
        if (current.isNotEmpty()) tokens += current.toString()
        return tokens
    }

    private fun expandPath(option: String, root: File): String =
        option.replace("%LISTS%", File(root, "lists").absolutePath + "/")
            .replace("%LUA%", File(root, "lua").absolutePath + "/")
            .replace("%BIN%", File(root, "bin").absolutePath + "/")
            .replace("\\", "/")
}
