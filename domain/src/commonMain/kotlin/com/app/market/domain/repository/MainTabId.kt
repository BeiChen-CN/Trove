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
        // 方案 A：默认展示黄金 4 栏（探索 / 分类 / 更新 / 我的），搜索与下载可通过顶栏入口或「我的」直达。
        val DefaultHidden: Set<MainTabId> = setOf(SEARCH, DOWNLOADS)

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
