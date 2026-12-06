package com.greeeatt.zapretandroid.core

import android.content.Context

data class AppSettings(
    val strategyFile: String = StrategyCatalog.all.first().fileName,
    val gameFilterMode: String = "disabled",
    val gameTcpPorts: String = "1024-65535",
    val gameUdpPorts: String = "1024-65535",
    val ipSetMode: String = "none",
    val youtubeWsMode: String = "ws-disorder",
    val autoStart: Boolean = false
) {
    companion object {
        private const val PREFS = "zapret_no_root_settings"

        fun load(context: Context): AppSettings {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return AppSettings(
                strategyFile = p.getString("strategy_file", StrategyCatalog.all.first().fileName)
                    ?: StrategyCatalog.all.first().fileName,
                gameFilterMode = p.getString("game_filter_mode", "disabled") ?: "disabled",
                gameTcpPorts = p.getString("game_tcp_ports", "1024-65535") ?: "1024-65535",
                gameUdpPorts = p.getString("game_udp_ports", "1024-65535") ?: "1024-65535",
                ipSetMode = p.getString("ipset_mode", "none") ?: "none",
                youtubeWsMode = p.getString("youtube_ws_mode", "ws-disorder") ?: "ws-disorder",
                autoStart = p.getBoolean("auto_start", false)
            )
        }

        fun save(context: Context, settings: AppSettings) {
            require(StrategyCatalog.all.any { it.fileName == settings.strategyFile })
            require(settings.gameFilterMode in setOf("disabled", "all", "tcp", "udp"))
            require(settings.ipSetMode in setOf("none", "loaded", "any"))
            require(settings.youtubeWsMode in setOf("disabled", "ws-fake", "ws-disorder", "ws-disorder2"))
            require(validPortExpression(settings.gameTcpPorts))
            require(validPortExpression(settings.gameUdpPorts))
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("strategy_file", settings.strategyFile)
                .putString("game_filter_mode", settings.gameFilterMode)
                .putString("game_tcp_ports", settings.gameTcpPorts)
                .putString("game_udp_ports", settings.gameUdpPorts)
                .putString("ipset_mode", settings.ipSetMode)
                .putString("youtube_ws_mode", settings.youtubeWsMode)
                .putBoolean("auto_start", settings.autoStart)
                .apply()
        }

        fun validPortExpression(value: String): Boolean {
            val normalized = value.replace(" ", "")
            if (normalized.isBlank() || normalized.length > 256) return false
            return normalized.split(",").all { segment ->
                val bounds = segment.split("-")
                if (bounds.size == 1) {
                    bounds[0].toIntOrNull()?.let { it in 1..65535 } ?: false
                } else if (bounds.size == 2) {
                    val first = bounds[0].toIntOrNull()
                    val last = bounds[1].toIntOrNull()
                    first != null && last != null && first in 1..65535 && last in first..65535
                } else false
            }
        }
    }

    fun effectiveTcpPorts(): String = when (gameFilterMode) {
        "all", "tcp" -> gameTcpPorts.replace(" ", "")
        else -> "12"
    }

    fun effectiveUdpPorts(): String = when (gameFilterMode) {
        "all", "udp" -> gameUdpPorts.replace(" ", "")
        else -> "12"
    }
}
