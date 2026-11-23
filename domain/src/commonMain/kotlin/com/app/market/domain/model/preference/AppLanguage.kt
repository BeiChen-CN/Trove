package com.app.market.domain.model.preference

enum class AppLanguage(val languageTag: String?) {
    SYSTEM(null),
    SIMPLIFIED_CHINESE("zh-Hans-CN"),
    TRADITIONAL_CHINESE_TAIWAN("zh-Hant-TW"),
    TRADITIONAL_CHINESE_HONG_KONG("zh-Hant-HK"),
    ENGLISH("en");

    companion object {
        fun fromLanguageTag(tag: String?): AppLanguage =
            entries.firstOrNull { it.languageTag.equals(tag, ignoreCase = true) } ?: SYSTEM
    }
}
