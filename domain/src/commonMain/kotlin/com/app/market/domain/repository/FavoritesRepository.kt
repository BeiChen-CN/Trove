package com.app.market.domain.repository

import com.app.market.domain.model.market.AppSource
import kotlinx.coroutines.flow.Flow

/** 收藏的应用；按来源、站内 id 与包名共同区分，换源或换仓库后视为不同条目。 */
data class FavoriteApp(
    val appId: Long,
    val packageName: String,
    val displayName: String,
    val icon: String,
    val source: AppSource,
    /** 仓库型来源的地址（GitHub / GitLab / 自建 F-Droid），其余为空。 */
    val openLink: String,
    val addedAt: Long,
)

interface FavoritesRepository {
    val favorites: Flow<List<FavoriteApp>>
    /** 切换收藏状态，返回切换后是否已收藏。 */
    suspend fun toggle(app: FavoriteApp): Boolean
    suspend fun remove(app: FavoriteApp)
}

/** GitHub / GitLab 的仓库订阅：包名到发布仓库的关联。 */
data class ReleaseAssociation(val packageName: String, val repository: String)

/** 从已安装应用清单元数据中识别出的候选 GitHub 仓库关联。 */
data class SuggestedReleaseAssociation(
    val packageName: String,
    val displayName: String,
    val repository: String,
)

/** 扫描本地已安装应用中声明的仓库提示；桌面端默认不支持。 */
interface InstalledRepoHintsRepository {
    val supported: Boolean get() = false
    suspend fun discover(): List<SuggestedReleaseAssociation> = emptyList()
}

enum class ReleaseSubscriptionStatus { OK, NO_MATCHING_APK, ARCHIVED, NOT_FOUND, RATE_LIMITED, FAILED }

/** 一次订阅诊断的结论；[movedTo] 非空表示仓库已改名或迁移到该路径。 */
data class ReleaseSubscriptionReport(
    val status: ReleaseSubscriptionStatus,
    val movedTo: String = "",
)

interface ReleaseAssociations {
    suspend fun all(): List<ReleaseAssociation>
    suspend fun remove(packageName: String, repository: String)

    val canDiscoverSuggestions: Boolean get() = false

    /** 扫描尚未关联的已安装应用，返回候选 GitHub 仓库关联。 */
    suspend fun discoverSuggestions(): List<SuggestedReleaseAssociation> = emptyList()

    /** 手动或按扫描建议建立包名到仓库的关联。 */
    suspend fun add(packageName: String, repository: String) {}

    /** 向仓库核实归档状态、最新发布以及是否有匹配的安装包。 */
    suspend fun diagnose(association: ReleaseAssociation): ReleaseSubscriptionReport

    /** 把订阅改指向新仓库地址，并带上原仓库的文件名规则。 */
    suspend fun moveTo(association: ReleaseAssociation, repository: String)
}
