package com.lagradost.quicknovel.util.translation.models

enum class TranslatorAgents(val title: String) {
    OFFLINE("offline"),
    ONLINE("online")
}

enum class TranslationEngineMode(val prefValue: String, val cacheTag: String) {
    ORIGINAL("original", "orig"),
    IMPROVED("improved", "imp");

    companion object {
        fun fromPref(value: String?): TranslationEngineMode {
            if (value.isNullOrBlank()) return ORIGINAL
            return entries.firstOrNull {
                it.prefValue.equals(value.trim(), ignoreCase = true) ||
                    it.name.equals(value.trim(), ignoreCase = true)
            } ?: ORIGINAL
        }
    }
}