package com.app.market.domain.repository

import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.market.GithubReadme
import com.app.market.domain.model.market.GithubRelease
import com.app.market.domain.model.market.GithubReleasePage
import com.app.market.domain.model.market.MarketAppInfo

/** 单个应用的 Release 渠道；[SYSTEM] 表示沿用全局「包含测试版更新」。 */
enum class ReleaseChannel(val token: String) {
    SYSTEM("system"), STABLE("stable"), PRERELEASE("prerelease");

    companion object {
        fun fromToken(raw: String?): ReleaseChannel = entries.firstOrNull { it.token == raw } ?: SYSTEM
    }
}

/** 按应用保存的 Release 规则；文件名规则为子串匹配，忽略大小写。 */
data class ReleaseRules(
    val include: String = "",
    val exclude: String = "",
    val channel: ReleaseChannel = ReleaseChannel.SYSTEM,
)

interface GithubRepository {
    suspend fun readme(app: MarketAppInfo): GithubReadme?

    /** 从第 0 页开始，后续页使用返回的 nextPage。 */
    suspend fun releases(app: MarketAppInfo, page: Int = 0): GithubReleasePage

    suspend fun cachedReadme(app: MarketAppInfo): GithubReadme? = null

    suspend fun cachedReleases(app: MarketAppInfo, page: Int = 0): GithubReleasePage? = null

    /** 根据所选发布重新读取资产并核验 APK。 */
    suspend fun downloadMeta(app: MarketAppInfo, release: GithubRelease, assetName: String? = null): DownloadMeta

    suspend fun releaseRules(app: MarketAppInfo): ReleaseRules

    suspend fun setReleaseRules(app: MarketAppInfo, rules: ReleaseRules)
}
