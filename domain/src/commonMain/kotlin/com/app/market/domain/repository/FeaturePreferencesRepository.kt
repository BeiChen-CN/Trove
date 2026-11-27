package com.app.market.domain.repository

import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.preference.FdroidMirror
import com.app.market.domain.model.update.UpdateSources
import com.app.market.domain.model.update.UpdateSelectionPolicy
import kotlinx.coroutines.flow.StateFlow

data class FeaturePreferences(
    val aggregateUpdates: Boolean = false,
    val commentSource: AppSource? = null,
    val recommendationSource: AppSource = AppSource.XIAOMI,
    val showRecommendationUpdates: Boolean = true,
    val includePrereleaseUpdates: Boolean = false,
    /** 聚合来源的优先级顺序：靠前者优先，只有靠前者不是最新版本时才顺移到下一来源。 */
    val aggregateSourceOrder: List<AppSource> = UpdateSources,
    val preferredUpdateSources: Map<String, AppSource> = emptyMap(),
    val onlyUnmeteredDownloads: Boolean = false,
    /** 计费网络下载前弹窗确认；关闭后不再提示。 */
    val meteredDownloadPrompt: Boolean = true,
    /** 底栏中隐藏的类别页签；首页偏好独立保存，首页被隐藏时由界面选择可见的回退页。 */
    val hiddenMainTabs: Set<MainTabId> = MainTabId.DefaultHidden,
    val appCategorySource: AppSource = AppSource.XIAOMI,
    val gameCategorySource: AppSource = AppSource.XIAOMI,
    /** 聚合更新时单个来源的超时时间，单位为秒。 */
    val aggregateSourceTimeoutSeconds: Int = 90,
    /** 空字符串表示关闭 GitHub Release 下载镜像。 */
    val githubReleaseMirror: String = "",
    val fdroidMirror: FdroidMirror = FdroidMirror.OFFICIAL,
) {
    val aggregateSources: Set<AppSource> get() = aggregateSourceOrder.toSet()
}

val FeaturePreferences.updateSelectionPolicy: UpdateSelectionPolicy
    get() = UpdateSelectionPolicy(includePrereleaseUpdates, preferredUpdateSources, aggregateSourceOrder)

val CommentSources = listOf(
    AppSource.XIAOMI, AppSource.KUAIBAO, AppSource.TAPTAP, AppSource.TENCENT, AppSource.APPCHINA,
    AppSource.X360, AppSource.SHOUDJI,
)
val RecommendationSources = listOf(AppSource.XIAOMI, AppSource.VIVO, AppSource.OPPO, AppSource.TAPTAP, AppSource.KUAIBAO)
val AppCategorySources = listOf(AppSource.XIAOMI, AppSource.HUAWEI, AppSource.OPPO, AppSource.GITHUB, AppSource.GOOGLE)
val GameCategorySources = AppCategorySources + AppSource.TAPTAP

fun effectiveCommentSource(preferred: AppSource?, app: AppSource): AppSource =
    preferred ?: if (app == AppSource.OPPO) AppSource.XIAOMI else app

/** 镜像前缀仅允许 HTTPS 域名、可选端口及普通路径，不接受用户信息、查询或片段。 */
fun isValidGithubReleaseMirror(value: String): Boolean {
    if (value.isEmpty()) return true
    val match = Regex("^https://([A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?)(?::([0-9]{1,5}))?(/(?:[A-Za-z0-9._~-]+/?)*)?$").matchEntire(value) ?: return false
    val host = match.groupValues[1]
    if (host.split('.').any { it.isEmpty() || it.startsWith('-') || it.endsWith('-') }) return false
    val port = match.groupValues[2]
    if (port.isNotEmpty() && port.toInt() !in 1..65535) return false
    return match.groupValues[3].split('/').none { it == "." || it == ".." }
}

interface FeaturePreferencesRepository {
    suspend fun setGithubReleaseMirror(value: String) {}
    suspend fun setFdroidMirror(mirror: FdroidMirror) {}

    val initialized: StateFlow<Boolean>
    val settings: StateFlow<FeaturePreferences>
    suspend fun setAggregateUpdates(value: Boolean)
    /** 保存单来源超时时间（秒）；实现应将数值限制在 15..300。 */
    suspend fun setAggregateSourceTimeoutSeconds(value: Int) {}
    suspend fun setCommentSource(value: AppSource?)
    suspend fun setRecommendationSource(value: AppSource)
    suspend fun setCategorySource(category: AppCategory, source: AppSource) {}
    suspend fun setShowRecommendationUpdates(value: Boolean)
    suspend fun setIncludePrereleaseUpdates(value: Boolean)

    /** 保存聚合来源及其优先级顺序；顺序即"优先使用靠前来源"的次序。 */
    suspend fun setAggregateSourceOrder(value: List<AppSource>)

    /** 无序设置的兼容入口：按枚举顺序落库；空集合没有意义，直接拒绝。 */
    suspend fun setAggregateSources(value: Set<AppSource>) {
        require(value.isNotEmpty()) { "at least one aggregate source is required" }
        setAggregateSourceOrder(UpdateSources.filter { it in value })
    }

    suspend fun setPreferredUpdateSource(packageName: String, source: AppSource?)
    suspend fun setOnlyUnmeteredDownloads(value: Boolean)
    suspend fun setMeteredDownloadPrompt(value: Boolean)
    suspend fun setHiddenMainTabs(value: Set<MainTabId>)
}
