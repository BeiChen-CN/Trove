package com.app.market.domain.repository

import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.market.GithubReadme
import com.app.market.domain.model.market.GithubRelease
import com.app.market.domain.model.market.GithubReleasePage
import com.app.market.domain.model.market.MarketAppInfo

interface GithubRepository {
    suspend fun readme(app: MarketAppInfo): GithubReadme?

    /** 从第 0 页开始，后续页使用返回的 nextPage。 */
    suspend fun releases(app: MarketAppInfo, page: Int = 0): GithubReleasePage

    suspend fun cachedReadme(app: MarketAppInfo): GithubReadme? = null

    suspend fun cachedReleases(app: MarketAppInfo, page: Int = 0): GithubReleasePage? = null

    /** 根据所选发布重新读取资产并核验 APK。 */
    suspend fun downloadMeta(app: MarketAppInfo, release: GithubRelease): DownloadMeta
}
