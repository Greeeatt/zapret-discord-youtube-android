package com.greeeatt.zapretandroid.core

import android.content.Context

data class EngineState(
    val status: String = "STOPPED",
    val detail: String = "Остановлен",
    val strategyFile: String = StrategyCatalog.all.first().fileName,
    val tcpProfiles: Int = 0,
    val unsupportedActions: Int = 0,
    val vpnConsentRequired: Boolean = true
)

object RuntimeState {
    private const val PREFS = "zapret_no_root_runtime"

    fun load(context: Context): EngineState {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return EngineState(
            status = p.getString("status", "STOPPED") ?: "STOPPED",
            detail = p.getString("detail", "Остановлен") ?: "Остановлен",
            strategyFile = p.getString("strategy", StrategyCatalog.all.first().fileName)
                ?: StrategyCatalog.all.first().fileName,
            tcpProfiles = p.getInt("tcp_profiles", 0),
            unsupportedActions = p.getInt("unsupported", 0),
            vpnConsentRequired = p.getBoolean("vpn_consent_required", true)
        )
    }

    fun save(
        context: Context,
        status: String,
        detail: String,
        strategyFile: String = AppSettings.load(context).strategyFile,
        tcpProfiles: Int = 0,
        unsupportedActions: Int = 0,
        vpnConsentRequired: Boolean = false
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("status", status)
            .putString("detail", detail)
            .putString("strategy", strategyFile)
            .putInt("tcp_profiles", tcpProfiles)
            .putInt("unsupported", unsupportedActions)
            .putBoolean("vpn_consent_required", vpnConsentRequired)
            .apply()
    }
}
