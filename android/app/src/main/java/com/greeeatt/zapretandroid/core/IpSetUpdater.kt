package com.greeeatt.zapretandroid.core

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object IpSetUpdater {
    private const val SOURCE =
        "https://raw.githubusercontent.com/Greeeatt/zapret-discord-youtube-android/main/.service/ipset-service.txt"
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val SENTINEL = "203.0.113.113/32"

    fun update(root: File): String {
        val lists = File(root, "lists").apply { mkdirs() }
        val target = File(lists, "ipset-all.txt")
        val backup = File(lists, "ipset-all.txt.backup")
        val temporary = File(lists, "ipset-all.txt.download")
        val connection = (URL(SOURCE).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ZapretAndroid-NoRoot/0.2")
        }

        return try {
            require(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "Сервер IPSet вернул HTTP ${connection.responseCode}"
            }
            var bytes = 0
            connection.inputStream.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytes += count
                        require(bytes <= MAX_BYTES) { "Размер IPSet превышает $MAX_BYTES байт" }
                        output.write(buffer, 0, count)
                    }
                }
            }

            val entries = temporary.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
            require(entries.isNotEmpty()) { "Скачанный IPSet пуст; исходный список сохранён" }
            require(entries.none { it == SENTINEL }) { "Получена служебная заглушка, файл не заменён" }
            require(entries.all(::validCidr)) { "IPSet содержит некорректные записи, файл не заменён" }

            if (target.exists()) {
                val current = target.readText().trim()
                if (current.isNotEmpty() && current != SENTINEL) target.copyTo(backup, overwrite = true)
            }
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
            "IPSet обновлён: ${entries.size} записей, $bytes байт."
        } finally {
            temporary.delete()
            connection.disconnect()
        }
    }

    private fun validCidr(value: String): Boolean {
        if (value.length > 64 || value.any(Char::isWhitespace)) return false
        val parts = value.split("/")
        if (parts.size !in 1..2) return false
        val address = parts[0]
        val prefix = parts.getOrNull(1)?.toIntOrNull()
        val v4 = address.count { it == '.' } == 3 &&
            address.split(".").all { segment ->
                segment.toIntOrNull()?.let { it in 0..255 } == true
            } &&
            (parts.size == 1 || prefix?.let { it in 0..32 } == true)
        val v6 = ':' in address &&
            address.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' || it == ':' || it == '.' } &&
            (parts.size == 1 || prefix?.let { it in 0..128 } == true)
        return v4 || v6
    }
}
