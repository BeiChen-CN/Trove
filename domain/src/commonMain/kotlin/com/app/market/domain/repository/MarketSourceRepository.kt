package com.app.market.domain.repository

import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.market.AppComments
import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.AppSubCategory
import com.app.market.domain.model.market.GameSubCategory
import com.app.market.domain.model.market.GithubRankingPage
import com.app.market.domain.model.market.CategoryOption
import com.app.market.domain.model.market.HistoricalVersion
import com.app.market.domain.model.market.HistoricalVersionPage
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import com.app.market.domain.model.today.TodayArticle
import com.app.market.domain.model.today.TodayFeedPage
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateResult
import kotlinx.coroutines.flow.Flow

/**
 * Unified market entry point used by the UI.
 *
 * A source is selected once here, rather than in every screen. Implementations may fall back to
 * Xiaomi for an operation that a third-party store does not expose; the returned app keeps the
 * source that actually owns its download URL.
 */
interface MarketSourceRepository {
    suspend fun search(source: AppSource, keyword: String, page: Int = 0): SearchPage

    suspend fun categoryApps(
        source: AppSource,
        category: AppCategory,
        subCategory: AppSubCategory,
        gameSubCategory: GameSubCategory,
        page: Int = 0,
    ): SearchPage = SearchPage(emptyList(), hasMore = false)

    /** 来源原生的分类或榜单选项；空列表表示该来源直接展示总榜。 */
    suspend fun categoryOptions(source: AppSource, category: AppCategory): List<CategoryOption> = emptyList()

    /** 获取来源原生分类或榜单的指定页。 */
    suspend fun browseCategory(source: AppSource, category: AppCategory, optionId: String?, page: Int = 0): SearchPage =
        SearchPage(emptyList(), hasMore = false)

    /** 手动刷新时清除同一分区、排序和星标条件下的旧分页。 */
    suspend fun githubRanking(
        category: AppCategory, page: Int = 0, recentlyUpdated: Boolean = false, minStars: Long = 0, refresh: Boolean = false,
    ): GithubRankingPage = GithubRankingPage(emptyList(), hasMore = false)

    /** 仅预取仓库榜单，不检查 Release 或下载 APK。 */
    suspend fun prefetchGithubRanking(category: AppCategory, page: Int, recentlyUpdated: Boolean, minStars: Long) {
        githubRanking(category, page, recentlyUpdated, minStars)
    }

    /**
     * GitHub 开发者（仓库 owner）名下的同主题开源应用，按星标排序。
     *
     * 用于 GitHub 应用详情页的「同开发者」区块；owner 从仓库路径（owner/repo）解析。
     */
    suspend fun githubDeveloperApps(category: AppCategory, owner: String, page: Int = 0): GithubRankingPage =
        GithubRankingPage(emptyList(), hasMore = false)

    suspend fun githubApkStatus(entry: com.app.market.domain.model.market.GithubRankingEntry): com.app.market.domain.model.market.GithubApkStatus =
        com.app.market.domain.model.market.GithubApkStatus(com.app.market.domain.model.market.GithubApkAvailability.UNKNOWN)

    suspend fun appDetail(
        source: AppSource,
        appId: Long,
        packageName: String,
        externalQuery: String? = null,
    ): AppDetail

    suspend fun cachedAppDetail(
        source: AppSource,
        appId: Long,
        packageName: String,
        externalQuery: String? = null,
    ): AppDetail? = null

    suspend fun appComments(source: AppSource, app: MarketAppInfo): AppComments

    suspend fun sameDeveloperApps(source: AppSource, app: MarketAppInfo): List<MarketAppInfo>

    /** Release 安装包规则：文件名包含 / 不包含，以及该应用的发布渠道。 */
    suspend fun releaseRules(app: MarketAppInfo): ReleaseRules = ReleaseRules()

    suspend fun setReleaseRules(app: MarketAppInfo, rules: ReleaseRules) = Unit

    suspend fun downloadMeta(source: AppSource, app: MarketAppInfo, keyword: String = app.displayName): DownloadMeta

    suspend fun downloadUpdateMeta(source: AppSource, app: MarketAppInfo): DownloadMeta

    suspend fun loadReconciledCachedUpdates(): List<MarketAppInfo>

    fun checkUpdatesFlow(source: AppSource): Flow<List<MarketAppInfo>>

    suspend fun checkManualUpdate(source: AppSource, request: ManualUpdateRequest): ManualUpdateResult

    suspend fun goldMiFeed(source: AppSource, page: Int = 0, pageSize: Int = 9): TodayFeedPage

    suspend fun todayArticle(source: AppSource, rId: String): TodayArticle

    /** 历史版本列表；仅声明了 [com.app.market.domain.model.market.SourceCapabilities.supportsHistoricalVersions] 的源有数据。 */
    suspend fun historicalVersions(
        source: AppSource,
        appId: Long,
        packageName: String,
        offset: Int = 0,
    ): HistoricalVersionPage

    suspend fun historicalDownloadMeta(source: AppSource, version: HistoricalVersion): DownloadMeta
}
