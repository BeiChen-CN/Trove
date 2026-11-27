package com.app.market.domain.repository

/**
 * 底栏类别标识。用户可逐个隐藏/显示，设置持久化在 [FeaturePreferences.hiddenMainTabs]。
 * 桌面端按平台能力裁剪「更新」，设置始终显示。
 */
enum class MainTabId(val token: String) {
    RECOMMENDATIONS("recommendations"),
    CATEGORY("category"),
    UPDATES("updates"),
    SEARCH("search"),
    SETTINGS("settings"),
    DOWNLOADS("downloads");

    companion object {
        val Configurable: List<MainTabId> = entries.filterNot { it == SETTINGS }
        val DefaultHidden: Set<MainTabId> = setOf(CATEGORY, UPDATES, DOWNLOADS)

        fun fromToken(raw: String?): MainTabId? =
            entries.firstOrNull { it.token.equals(raw, ignoreCase = true) }

        fun parse(raw: String?): Set<MainTabId> {
            if (raw == null) return DefaultHidden
            return raw.split(',').mapNotNull(::fromToken).filterNot { it == SETTINGS }.toSet()
        }

        fun serialize(tabs: Set<MainTabId>): String =
            Configurable.filter { it in tabs }.joinToString(",") { it.token }
    }
}
