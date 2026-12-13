package com.app.market.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.market.domain.exception.GithubRankingRateLimitException
import com.app.market.domain.model.download.DownloadState
import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.AppSubCategory
import com.app.market.domain.model.market.CategoryOption
import com.app.market.domain.model.market.GameSubCategory
import com.app.market.domain.model.market.GithubRankingEntry
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.isDownloadBlocked
import com.app.market.domain.model.market.isReservation
import com.app.market.domain.repository.DownloadRepository
import com.app.market.domain.repository.FeaturePreferencesRepository
import com.app.market.domain.repository.MarketSourceRepository
import com.app.market.domain.repository.PackageRepository
import com.app.market.platform.UiPlatform
import com.app.market.ui.model.AppActionKind
import com.app.market.ui.model.SearchResultItem
import com.app.market.ui.model.resolveActionKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch

@Immutable
data class CategoryUiState(
    val items: List<SearchResultItem> = emptyList(),
    val recentlyUpdated: Boolean = false,
    val ranking: List<GithubRankingEntry> = emptyList(),
    /** GitHub 榜单星标下限；0 表示不筛选。 */
    val minStars: Long = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val errorMessage: String = "",
    val source: AppSource? = null,
    val options: List<CategoryOption> = emptyList(),
    val selectedOptionId: String? = null,
    val optionsLoaded: Boolean = false,
    val failed: Boolean = false,
    val rankingRateLimited: Boolean = false,
) {
    val isEmpty: Boolean get() = items.isEmpty() && ranking.isEmpty()
}

@Immutable
data class CategorySelection(
    val appSubCategory: AppSubCategory = AppSubCategory.TOOLS,
    val gameSubCategory: GameSubCategory = GameSubCategory.ALL,
)

/** 榜单条目转市场应用信息：appId/packageName 为空，进详情时以 externalQuery=仓库链接解析。 */
internal fun GithubRankingEntry.toMarketAppInfo() = MarketAppInfo(
    appId = 0L, packageName = "", displayName = name,
    publisherName = repository.substringBeforeLast('/'),
    versionName = "", versionCode = 0, icon = iconUrl,
    apkSize = 0, ratingScore = 0.0, changeLog = "", openLink = repoUrl, source = AppSource.GITHUB,
)

/** 游戏 / 应用分区分别保存来源、选项和分页。 */
class CategoryViewModel(
    private val sources: MarketSourceRepository,
    private val packages: PackageRepository,
    private val downloads: DownloadRepository,
    private val uiPlatform: UiPlatform,
    private val preferences: FeaturePreferencesRepository,
) : ViewModel() {
    private val _selection = MutableStateFlow(CategorySelection())
    val selection: StateFlow<CategorySelection> = _selection.asStateFlow()

    private val _states = MutableStateFlow<Map<AppCategory, CategoryUiState>>(emptyMap())
    val states: StateFlow<Map<AppCategory, CategoryUiState>> = _states.asStateFlow()

    val downloadStates: StateFlow<Map<String, DownloadState>> = downloads.states
    private val jobs = mutableMapOf<AppCategory, Job>()
    private val prefetchJobs = mutableMapOf<AppCategory, Job>()
    private val pages = mutableMapOf<AppCategory, Int>()
    private val pendingDownloads = mutableSetOf<String>()
    private val requested = mutableSetOf<AppCategory>()
    private val generations = mutableMapOf<AppCategory, Int>()
    private val pendingSources = mutableMapOf<AppCategory, AppSource>()
    private val sourceLocks = AppCategory.entries.associateWith { Mutex() }

    init {
        viewModelScope.launch {
            preferences.initialized.first { it }
            preferences.settings.collect { settings ->
                for (category in AppCategory.entries) {
                    val source = if (category == AppCategory.APPS) settings.appCategorySource else settings.gameCategorySource
                    val pending = pendingSources[category]
                    if (pending != null && pending != source) continue
                    if (pending == source) pendingSources.remove(category)
                    if (_states.value[category]?.source != source) changeSource(category, source)
                }
            }
        }
    }

    fun selectSource(category: AppCategory, source: AppSource?) {
        if (source == null || _states.value[category]?.source == source) return
        pendingSources[category] = source
        changeSource(category, source)
        viewModelScope.launch {
            sourceLocks.getValue(category).withLock {
                if (pendingSources[category] == source) {
                    try {
                        preferences.setCategorySource(category, source)
                    } catch (error: Exception) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        if (pendingSources[category] == source) {
                            pendingSources.remove(category)
                            update(category) { it.copy(failed = true, errorMessage = error.message.orEmpty()) }
                        }
                    }
                }
            }
        }
    }

    private fun changeSource(category: AppCategory, source: AppSource) {
        jobs[category]?.cancel()
        prefetchJobs.remove(category)?.cancel()
        generations[category] = (generations[category] ?: 0) + 1
        pages[category] = 0
        val state = CategoryUiState(source = source)
        update(category) { state }
        if (category in requested) load(category, replace = true)
        else if (source == AppSource.GITHUB) prefetch(category, 0, state)
    }

    private fun prefetch(category: AppCategory, page: Int, state: CategoryUiState) {
        val generation = generations[category]
        prefetchJobs.remove(category)?.cancel()
        prefetchJobs[category] = viewModelScope.launch {
            // 留出快速切换筛选条件的时间；若前台已开始加载该页，则无需再预取。
            delay(500)
            if (generation != generations[category]) return@launch
            runCatchingCancellable {
                sources.prefetchGithubRanking(category, page, state.recentlyUpdated, state.minStars)
            }
        }
    }

    fun sortGithubRanking(category: AppCategory, recentlyUpdated: Boolean, minStars: Long = 0) {
        val state = _states.value[category] ?: return
        if (state.source != AppSource.GITHUB) return
        if (state.recentlyUpdated == recentlyUpdated && state.minStars == minStars) return
        update(category) { it.copy(recentlyUpdated = recentlyUpdated, minStars = minStars) }
        reload(category)
    }

    suspend fun githubApkStatus(entry: GithubRankingEntry) = sources.githubApkStatus(entry)

    fun selectOption(category: AppCategory, optionId: String) {
        val state = _states.value[category] ?: return
        if (state.selectedOptionId == optionId || state.options.none { it.id == optionId }) return
        update(category) { it.copy(selectedOptionId = optionId) }
        reload(category)
    }

    fun selectAppSubCategory(value: AppSubCategory) {
        _selection.update { it.copy(appSubCategory = value) }
        reload(AppCategory.APPS)
    }

    fun selectGameSubCategory(value: GameSubCategory) {
        _selection.update { it.copy(gameSubCategory = value) }
        reload(AppCategory.GAMES)
    }

    fun ensureLoaded(category: AppCategory) {
        requested.add(category)
        val state = _states.value[category]
        if (state?.source == null || !state.isEmpty || state.loading || state.failed || state.optionsLoaded) return
        load(category, replace = true)
    }

    fun refresh(category: AppCategory) {
        prefetchJobs.remove(category)?.cancel()
        load(category, replace = true, refresh = true)
    }

    fun retry(category: AppCategory) {
        val state = _states.value[category] ?: return
        load(category, replace = state.isEmpty || pages[category] == 0)
    }

    fun loadMore(category: AppCategory) {
        val state = _states.value[category] ?: return
        if (state.loading || state.loadingMore || state.failed || !state.hasMore || state.isEmpty) return
        load(category, replace = false)
    }

    private fun reload(category: AppCategory) {
        prefetchJobs.remove(category)?.cancel()
        pages[category] = 0
        update(category) { it.copy(items = emptyList(), ranking = emptyList(), hasMore = true, errorMessage = "", failed = false) }
        load(category, replace = true)
    }

    private fun load(category: AppCategory, replace: Boolean, refresh: Boolean = false) {
        if (jobs[category]?.isActive == true) {
            if (!replace) return
            jobs[category]?.cancel()
        }
        val state = _states.value[category] ?: return
        val source = state.source ?: return
        val selection = _selection.value
        if (replace) pages[category] = 0
        val page = pages[category] ?: 0
        val generation = (generations[category] ?: 0) + 1
        generations[category] = generation
        update(category) { it.copy(loading = replace, loadingMore = !replace, errorMessage = "", failed = false, rankingRateLimited = false) }
        jobs[category] = viewModelScope.launch {
            if (source == AppSource.GITHUB) {
                val result = runCatchingCancellable {
                    sources.githubRanking(category, page, state.recentlyUpdated, state.minStars, refresh)
                }
                coroutineContext.ensureActive()
                if (generations[category] != generation) return@launch
                val fetched = result.getOrNull()
                if (fetched == null) {
                    val error = result.exceptionOrNull()
                    update(category) { it.copy(loading = false, loadingMore = false, failed = true,
                        errorMessage = error?.message.orEmpty(), rankingRateLimited = error is GithubRankingRateLimitException) }
                    return@launch
                }
                val existing = if (replace) emptyList() else _states.value[category]?.ranking.orEmpty()
                val combined = (existing + fetched.items).distinctBy { it.repository.lowercase() }
                pages[category] = page + 1
                update(category) { it.copy(ranking = combined, loading = false, loadingMore = false,
                    hasMore = fetched.hasMore, optionsLoaded = true) }
                if (fetched.hasMore && combined.isNotEmpty()) prefetch(category, page + 1, state)
                return@launch
            }
            val result = runCatchingCancellable {
                var optionId = state.selectedOptionId
                if (source != AppSource.XIAOMI && !state.optionsLoaded) {
                    val options = sources.categoryOptions(source, category)
                    coroutineContext.ensureActive()
                    if (generations[category] != generation) return@launch
                    optionId = options.firstOrNull()?.id
                    update(category) { it.copy(options = options, selectedOptionId = optionId, optionsLoaded = true) }
                }
                if (source == AppSource.XIAOMI) {
                    sources.categoryApps(source, category, selection.appSubCategory, selection.gameSubCategory, page)
                } else {
                    sources.browseCategory(source, category, optionId, page)
                }
            }
            if (generations[category] != generation) return@launch
            val fetched = result.getOrNull()
            if (fetched == null) {
                update(category) { it.copy(loading = false, loadingMore = false, failed = true,
                    errorMessage = result.exceptionOrNull()?.message.orEmpty()) }
                return@launch
            }
            val existing = if (replace) emptyList() else _states.value[category]?.items.orEmpty()
            val known = existing.mapTo(HashSet()) { it.app.packageName }
            val incoming = runCatchingCancellable { resolveItems(fetched.items.filter { known.add(it.packageName) }) }
            if (generations[category] != generation) return@launch
            if (incoming.isFailure) {
                update(category) { it.copy(loading = false, loadingMore = false, failed = true,
                    errorMessage = incoming.exceptionOrNull()?.message.orEmpty()) }
                return@launch
            }
            pages[category] = page + 1
            update(category) { it.copy(items = existing + incoming.getOrThrow(), loading = false,
                loadingMore = false, hasMore = fetched.hasMore && fetched.items.isNotEmpty(), optionsLoaded = true) }
        }
    }

    private fun update(category: AppCategory, transform: (CategoryUiState) -> CategoryUiState) {
        _states.update { it + (category to transform(it[category] ?: CategoryUiState())) }
    }

    private suspend fun resolveItems(apps: List<MarketAppInfo>): List<SearchResultItem> {
        if (apps.isEmpty()) return emptyList()
        val installed = packages.installedVersionCodes(apps.map { it.packageName })
        return apps.map { app ->
            val code = installed[app.packageName] ?: 0L
            val resolved = app.copy(installedVersionCode = code)
            SearchResultItem(resolved, actionKind(resolved, code))
        }
    }

    private fun actionKind(app: MarketAppInfo, installedVersionCode: Long): AppActionKind =
        if (app.isReservation()) AppActionKind.RESERVE
        else if (installedVersionCode > 0L && app.isDownloadBlocked()) AppActionKind.OPEN
        else resolveActionKind(installedVersionCode, app.versionCode)

    fun onAction(item: SearchResultItem) {
        when (item.actionKind) {
            AppActionKind.RESERVE -> Unit
            AppActionKind.OPEN -> {
                val app = item.app
                val opened = if (app.source.capabilities.prefersOpenLinkLaunch) {
                    packages.openLink(app.openLink) || packages.openApp(app.packageName)
                } else {
                    packages.openApp(app.packageName) || packages.openLink(app.openLink)
                }
                if (!opened) uiPlatform.showToast(app.displayName)
            }

            else -> download(item.app, item.actionKind == AppActionKind.UPDATE)
        }
    }

    fun download(app: MarketAppInfo, update: Boolean = false) {
        if (app.isDownloadBlocked()) return
        if (!pendingDownloads.add(app.packageName)) return
        viewModelScope.launch {
            try {
                runCatchingCancellable {
                    if (update) sources.downloadUpdateMeta(app.source, app) else sources.downloadMeta(app.source, app)
                }
                    .onSuccess { downloads.start(it) }
                    .onFailure { uiPlatform.showToast(it.message ?: "Download failed") }
            } finally {
                pendingDownloads.remove(app.packageName)
            }
        }
    }

    fun installDownloaded(packageName: String) = downloads.install(packageName)
    fun cancelDownload(packageName: String) = downloads.cancel(packageName)
}
