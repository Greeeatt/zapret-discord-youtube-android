package com.greeeatt.zapretandroid.core

data class StrategySpec(
    val fileName: String,
    val title: String,
    val family: String
)

object StrategyCatalog {
    val all = listOf(
        StrategySpec("general.bat", "General", "Основная"),
        StrategySpec("general (ALT).bat", "ALT", "ALT"),
        StrategySpec("general (ALT2).bat", "ALT 2", "ALT"),
        StrategySpec("general (ALT3).bat", "ALT 3", "ALT"),
        StrategySpec("general (ALT4).bat", "ALT 4", "ALT"),
        StrategySpec("general (ALT5).bat", "ALT 5", "ALT"),
        StrategySpec("general (ALT6).bat", "ALT 6", "ALT"),
        StrategySpec("general (ALT7).bat", "ALT 7", "ALT"),
        StrategySpec("general (ALT8).bat", "ALT 8", "ALT"),
        StrategySpec("general (ALT9).bat", "ALT 9", "ALT"),
        StrategySpec("general (ALT10).bat", "ALT 10", "ALT"),
        StrategySpec("general (ALT11).bat", "ALT 11", "ALT"),
        StrategySpec("general (ALT12).bat", "ALT 12", "ALT"),
        StrategySpec("general (ALT13).bat", "ALT 13", "ALT"),
        StrategySpec("general (ALT14).bat", "ALT 14", "ALT"),
        StrategySpec("general (EXP).bat", "EXP", "Экспериментальная"),
        StrategySpec("general (FAKE TLS AUTO).bat", "FAKE TLS AUTO", "FAKE TLS AUTO"),
        StrategySpec("general (FAKE TLS AUTO ALT).bat", "FAKE TLS AUTO ALT", "FAKE TLS AUTO"),
        StrategySpec("general (FAKE TLS AUTO ALT2).bat", "FAKE TLS AUTO ALT 2", "FAKE TLS AUTO"),
        StrategySpec("general (FAKE TLS AUTO ALT3).bat", "FAKE TLS AUTO ALT 3", "FAKE TLS AUTO"),
        StrategySpec("general (FAKE TLS AUTO ALT4).bat", "FAKE TLS AUTO ALT 4", "FAKE TLS AUTO"),
        StrategySpec("general (SIMPLE FAKE).bat", "SIMPLE FAKE", "SIMPLE FAKE"),
        StrategySpec("general (SIMPLE FAKE ALT).bat", "SIMPLE FAKE ALT", "SIMPLE FAKE"),
        StrategySpec("general (SIMPLE FAKE ALT2).bat", "SIMPLE FAKE ALT 2", "SIMPLE FAKE")
    )

    fun find(fileName: String): StrategySpec =
        all.firstOrNull { it.fileName == fileName } ?: all.first()
}
