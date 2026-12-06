package com.greeeatt.zapretandroid.core

import android.content.Context
import java.io.File
import java.io.FileOutputStream

object AssetInstaller {
    fun install(context: Context): File {
        val root = File(context.filesDir, "zapret")
        root.mkdirs()
        copyTree(context, "", root)
        listOf("bin", "lists", "lua", "utils", "logs").forEach { File(root, it).mkdirs() }
        ensureUserFiles(root)
        return root
    }

    private fun copyTree(context: Context, relative: String, destination: File) {
        val children = context.assets.list(relative) ?: emptyArray()
        if (children.isNotEmpty()) {
            destination.mkdirs()
            children.forEach { child ->
                val next = if (relative.isEmpty()) child else "$relative/$child"
                copyTree(context, next, File(destination, child))
            }
            return
        }
        if (relative.isEmpty()) return
        val shouldRefresh = relative.endsWith(".bat") || relative.startsWith("lua/")
        if (destination.exists() && !shouldRefresh) return

        destination.parentFile?.mkdirs()
        val tmp = File(destination.parentFile, destination.name + ".tmp")
        context.assets.open(relative).use { input ->
            FileOutputStream(tmp).use { output -> input.copyTo(output) }
        }
        if (!tmp.renameTo(destination)) {
            tmp.copyTo(destination, overwrite = true)
            tmp.delete()
        }
    }

    private fun ensureUserFiles(root: File) {
        val files = mapOf(
            "lists/ipset-all.txt" to "203.0.113.113/32\n",
            "lists/ipset-exclude-user.txt" to "",
            "lists/list-general-user.txt" to "",
            "lists/list-exclude-user.txt" to "",
            "utils/game_filter.enabled" to "mode=disabled\ntcp=1024-65535\nudp=1024-65535\n",
            "utils/youtube_ws.enabled" to "mode=ws-disorder\n"
        )
        files.forEach { (name, value) ->
            val file = File(root, name)
            if (!file.exists()) {
                file.parentFile?.mkdirs()
                file.writeText(value)
            }
        }
    }

    fun availableFakeFiles(root: File): List<String> =
        File(root, "bin").listFiles()
            ?.filter { it.isFile && it.extension.equals("bin", true) }
            ?.map { it.name }
            ?.filterNot { it.startsWith("ACTIVE_", true) }
            ?.sorted()
            ?: emptyList()

    fun replaceActiveFake(root: File, activeName: String, sourceName: String) {
        require(activeName in setOf("ACTIVE_DISCORD_UDP.bin", "ACTIVE_GAME_UDP.bin"))
        require(sourceName in availableFakeFiles(root))
        val directory = File(root, "bin")
        val tmp = File(directory, "$activeName.tmp")
        File(directory, sourceName).copyTo(tmp, overwrite = true)
        val target = File(directory, activeName)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }
}
