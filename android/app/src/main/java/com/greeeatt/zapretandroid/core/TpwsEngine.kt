package com.greeeatt.zapretandroid.core

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

class TpwsEngine(private val context: Context) {
    private var process: Process? = null
    private var logFile: File? = null

    @Synchronized
    fun start(root: File, compiled: CompiledStrategy) {
        check(compiled.canRun) { "В этом профиле нет TCP-действий, совместимых с безroot stream engine." }
        stop()

        val executable = File(context.applicationInfo.nativeLibraryDir, "libtpws.so")
        require(executable.isFile && executable.length() > 0) {
            "В APK отсутствует tpws для архитектуры этого устройства."
        }
        require(executable.setExecutable(true, false) || executable.canExecute()) {
            "Не удалось выставить право исполнения tpws."
        }

        val logs = File(root, "logs").apply { mkdirs() }
        val output = File(logs, "tpws.log")
        logFile = output
        val command = listOf(executable.absolutePath) + compiled.arguments
        val started = ProcessBuilder(command)
            .directory(root)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(output))
            .start()
        process = started

        Thread.sleep(450)
        if (!started.isAlive) {
            val detail = output.takeIf { it.exists() }?.readLines()?.takeLast(40)?.joinToString("\n").orEmpty()
            process = null
            throw IllegalStateException("tpws завершился при запуске. $detail")
        }
        LogStore.append(
            context,
            "tpws запущен: \${compiled.sourceFile}; TCP-профилей=\${compiled.compatibleProfiles}; " +
                "перенесённых действий=\${compiled.translatedActions}; несовместимых типов=\${compiled.unsupportedActions.size}"
        )
    }

    @Synchronized
    fun stop() {
        val current = process ?: return
        process = null
        runCatching { current.destroy() }
        runCatching {
            if (!current.waitFor(2, TimeUnit.SECONDS)) {
                current.destroyForcibly()
                current.waitFor(1, TimeUnit.SECONDS)
            }
        }
    }

    @Synchronized
    fun isRunning(): Boolean = process?.isAlive == true

    fun readLog(maxLines: Int = 300): String =
        logFile?.takeIf { it.exists() }?.readLines()?.takeLast(maxLines)?.joinToString("\n")
            ?: "Лог tpws пока пуст."
}
