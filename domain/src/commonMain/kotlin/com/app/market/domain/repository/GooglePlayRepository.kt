package com.app.market.domain.repository

import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.CategoryOption
import com.app.market.domain.model.market.HistoricalVersion
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateResult

/** Google Play 交付与版本查询边界；搜索和详情继续由公开网页提供。 */
interface GooglePlayRepository {
    suspend fun categoryOptions(category: AppCategory): List<CategoryOption>
    suspend fun browseCategory(category: AppCategory, optionId: String?, page: Int): SearchPage
    suspend fun queryVersion(packageName: String): GooglePlayAppVersion
    suspend fun downloadMeta(app: MarketAppInfo): DownloadMeta
    suspend fun historicalDownloadMeta(version: HistoricalVersion): DownloadMeta
    suspend fun checkUpdates(): List<MarketAppInfo>
    suspend fun checkManualUpdate(request: ManualUpdateRequest): ManualUpdateResult
    fun close() = Unit
}

/** 与包名绑定的 Google Play 版本信息。 */
data class GooglePlayAppVersion(val packageName: String, val versionCode: Long, val versionName: String)
