package com.greeeatt.zapretandroid.core

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object LogStore {
    private fun appFile(context: Context): File =
        File(File(context.filesDir, "zapret/logs").apply { mkdirs() }, "app.log")

    @Synchronized
    fun append(context: Context, message: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        appFile(context).appendText("[$stamp] $message\n")
    }

    fun read(context: Context, maxLines: Int = 300): String =
        appFile(context).takeIf { it.exists() }?.readLines()?.takeLast(maxLines)?.joinToString("\n")
            ?: "Журнал пока пуст."
}
