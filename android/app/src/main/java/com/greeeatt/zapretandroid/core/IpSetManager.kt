package com.greeeatt.zapretandroid.core

import java.io.File

object IpSetManager {
    private const val SENTINEL = "203.0.113.113/32"

    fun apply(root: File, mode: String) {
        require(mode in setOf("none", "loaded", "any"))
        val list = File(root, "lists/ipset-all.txt")
        val backup = File(root, "lists/ipset-all.txt.backup")
        list.parentFile?.mkdirs()
        if (!list.exists()) list.writeText("$SENTINEL\n")
        val content = list.readText().trim()
        val dummy = content == SENTINEL
        val empty = content.isEmpty()
        if (!dummy && !empty) list.copyTo(backup, overwrite = true)

        when (mode) {
            "none" -> list.writeText("$SENTINEL\n")
            "any" -> list.writeText("")
            "loaded" -> if (dummy || empty) {
                require(backup.exists() && backup.length() > 0) {
                    "Нет сохранённого IPSet. Обновите список перед режимом Loaded."
                }
                backup.copyTo(list, overwrite = true)
            }
        }
    }
}
