package com.app.market.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import com.app.market.domain.repository.AppLanguageRepository
import com.app.market.platform.AppStrings
import androidx.lifecycle.viewModelScope
import com.app.market.domain.exception.ReleaseAssetFilterException
import com.app.market.resources.Res
import com.app.market.resources.release_filter_no_match
import com.app.market.domain.model.download.DownloadState
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import com.app.market.domain.model.market.isDownloadBlocked
import com.app.market.domain.model.market.isReservation
import com.app.market.domain.repository.DownloadRepository
import com.app.market.domain.repository.FeaturePreferencesRepository
import com.app.market.domain.repository.MarketSourceRepository
import com.app.market.domain.repository.PackageRepository
import com.app.market.domain.repository.SearchHistoryRepository
import com.app.market.domain.repository.UpdatePreferencesRepository
import com.app.market.platform.UiPlatform
import com.app.market.ui.model.AppActionKind
import com.app.market.ui.model.SearchResultItem
import com.app.market.ui.model.resolveActionKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 每个来源独立翻页，各自的结尾位置可能不同。 */
@Immutable
data class SourcePaging(val page: Int = 0, val hasMore: Boolean = false)

@Immutable
data class SearchUiState(
    val keyword: String = "",
    val loading: Boolean = false,
    val errorMessage: String = "",
    val showNoResults: Boolean = false,
    val results: List<SearchResultGroup> = emptyList(),
    val history: List<String> = emptyList(),
    val selectedHistory: String? = null,
    /** Keyword the current [results] belong to (may differ from the live input [keyword]). */
    val activeKeyword: String = "",
    val paging: Map<AppSource, SourcePaging> = emptyMap(),
    val loadingMore: Boolean = false,
    val paginationFailed: Boolean = false,
    /** Bumps on every completed search; used to invalidate an in-flight page load and reset scroll. */
    val searchEpoch: Int = 0,
    val sources: Set<AppSource> = AppSource.Default,
    val exactSearch: Boolean = false,
) {
    val hasMore: Boolean get() = paging.values.any { it.hasMore }
}

@Immutable
data class SearchResultGroup(val candidates: List<SearchResultItem>) {
    val primary: SearchResultItem get() = candidates.first()
    val app: MarketAppInfo get() = primary.app
}

internal fun MarketAppInfo.searchCandidateId(): String =
    if (source == AppSource.FDROID_CUSTOM) "${source.token}:$appId" else source.token

private val searchCandidateOrder = compareBy<MarketAppInfo> { it.isDownloadBlocked() || it.isReservation() }
    .thenByDescending { it.versionCode }
    .thenBy { it.source.ordinal }

/** Cap pages fetched per load-more trigger so an all-duplicate tail can't spin indefinitely. */
private const val MAX_PAGES_PER_LOAD = 5

internal fun matchingApps(apps: List<MarketAppInfo>, keyword: String, enabled: Boolean): List<MarketAppInfo> {
    if (!enabled) return apps
    fun normalize(value: String) = value.lowercase().filterNot { it.isWhitespace() || it == '-' || it == '_' || it == '‐' || it == '‑' || it == '–' || it == '—' }
    val target = normalize(keyword)
    return apps.filter { app ->
        app.source in setOf(AppSource.GITHUB, AppSource.GITLAB, AppSource.LSPOSED) ||
            (target.isNotEmpty() && (normalize(app.displayName) == target || normalize(app.packageName) == target))
    }
}

class SearchViewModel(
    private val sources: MarketSourceRepository,
    private val historyStore: SearchHistoryRepository,
    private val updatePrefs: UpdatePreferencesRepository,
    private val packages: PackageRepository,
    private val downloads: DownloadRepository,
    private val uiPlatform: UiPlatform,
    private val features: FeaturePreferencesRepository,
    appLanguagePreferences: AppLanguageRepository? = null,
) : ViewModel() {
    private val strings = AppStrings(appLanguagePreferences)

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    val downloadStates: StateFlow<Map<String, DownloadState>> = downloads.states
    private val pendingDownloads = mutableSetOf<String>()
    private var searchJob: Job? = null
    private var pageJob: Job? = null
    private var submittedKeyword: String = ""

    init {
        viewModelScope.launch { reloadHistory() }
        viewModelScope.launch {
            updatePrefs.searchSources.collect { sources ->
                val changed = _uiState.value.sources != sources
                _uiState.update { it.copy(sources = sources) }
                // 源变了旧结果就不作数，按当前关键词重搜
                if (changed) rerunActiveSearch()
            }
        }
        viewModelScope.launch {
            var activeMirror = features.settings.value.fdroidMirror
            features.settings.collect { settings ->
                if (settings.fdroidMirror == activeMirror) return@collect
                activeMirror = settings.fdroidMirror
                if (AppSource.FDROID in _uiState.value.sources && submittedKeyword.isNotBlank()) {
                    executeSearch(submittedKeyword, recordHistory = false, keepResults = false)
                }
            }
        }
        viewModelScope.launch {
            updatePrefs.exactSearch.collect { enabled ->
                val changed = _uiState.value.exactSearch != enabled
                _uiState.update { it.copy(exactSearch = enabled) }
                if (changed && submittedKeyword.isNotBlank()) {
                    executeSearch(submittedKeyword, recordHistory = false, keepResults = false)
                }
            }
        }
        viewModelScope.launch {
            packages.changes.collect { change ->
                _uiState.update { state ->
                    state.copy(
                        results = state.results.map { group ->
                            if (group.app.packageName != change.packageName) group
                            else group.copy(candidates = group.candidates.map { item ->
                                val installedVersionCode = change.installedVersionCode ?: 0L
                                val app = item.app.copy(
                                    installedVersionCode = installedVersionCode,
                                    installedVersionName = change.installedVersionName,
                                )
                                SearchResultItem(app, searchActionKind(app, installedVersionCode))
                            })
                        },
                    )
                }
            }
        }
    }

    fun setKeyword(value: String) {
        // Clearing the field drops results (history reappears) and resets pagination so infinite-scroll
        // won't refetch the old query; the in-flight search is cancelled so its late result can't repopulate.
        if (value.isBlank()) {
            searchJob?.cancel()
            searchJob = null
            pageJob?.cancel()
            pageJob = null
            submittedKeyword = ""
            _uiState.update {
                it.copy(
                    keyword = value,
                    loading = false,
                    results = emptyList(),
                    showNoResults = false,
                    errorMessage = "",
                    activeKeyword = "",
                    paging = emptyMap(),
                    loadingMore = false,
                    paginationFailed = false,
                )
            }
        } else {
            _uiState.update { it.copy(keyword = value) }
        }
    }

    fun setSearchSource(source: AppSource) = setSearchSources(setOf(source))

    fun setSearchSources(sources: Set<AppSource>) {
        if (sources.isNotEmpty()) viewModelScope.launch { updatePrefs.setSearchSources(sources) }
    }

    fun clearSearch() {
        // Cancel the in-flight search and drop loading; else the spinner stays up and the late result
        // repopulates the just-cancelled search.
        searchJob?.cancel()
        searchJob = null
        pageJob?.cancel()
        pageJob = null
        submittedKeyword = ""
        _uiState.update {
            it.copy(
                keyword = "",
                loading = false,
                results = emptyList(),
                showNoResults = false,
                errorMessage = "",
                selectedHistory = null,
                activeKeyword = "",
                paging = emptyMap(),
                loadingMore = false,
                paginationFailed = false,
            )
        }
    }

    fun selectHistory(keyword: String?) = _uiState.update { it.copy(selectedHistory = keyword) }

    fun searchWith(keyword: String) {
        _uiState.update { it.copy(keyword = keyword) }
        runSearch()
    }

    fun runSearch() {
        val keyword = _uiState.value.keyword.trim()
        if (keyword.isBlank() || _uiState.value.loading) return
        executeSearch(keyword, recordHistory = true, keepResults = keyword == _uiState.value.activeKeyword)
    }

    private fun rerunActiveSearch() {
        val keyword = _uiState.value.keyword.trim()
        if (keyword.isBlank()) {
            clearSearch()
            return
        }
        executeSearch(keyword, recordHistory = false, keepResults = false)
    }

    private fun executeSearch(keyword: String, recordHistory: Boolean, keepResults: Boolean) {
        searchJob?.cancel()
        pageJob?.cancel()
        pageJob = null
        submittedKeyword = keyword
        _uiState.update {
            it.copy(
                loading = true,
                loadingMore = false,
                paginationFailed = false,
                searchEpoch = it.searchEpoch + 1,
                errorMessage = "",
                showNoResults = false,
                results = if (keepResults) it.results else emptyList(),
                activeKeyword = if (keepResults) it.activeKeyword else "",
                paging = if (keepResults) it.paging else emptyMap(),
            )
        }
        if (recordHistory) {
            // 历史写入独立于 searchJob：清空搜索会取消 searchJob，不应连带丢掉刚搜过的词
            viewModelScope.launch {
                historyStore.add(keyword)
                reloadHistory()
            }
        }
        searchJob = viewModelScope.launch {
            val sources = _uiState.value.sources
            val exact = _uiState.value.exactSearch
            val fetched = fetchPages(keyword, sources.associateWith { 0 })
            // 单源故障不该挡住另一源的结果
            if (fetched.values.none { it.isSuccess }) {
                val failure = firstError(fetched)
                val message = if (failure is ReleaseAssetFilterException) strings.getString(Res.string.release_filter_no_match) else failure?.message ?: "Search failed"
                _uiState.update { it.copy(loading = false, errorMessage = message) }
                return@launch
            }
            val items = mergeResults(emptyList(), matchingApps(orderedApps(fetched), keyword, exact))
            val failedSources = fetched.filterValues { it.isFailure }.keys
            val paging = pagingOf(fetched, sources.associateWith { 0 }) +
                failedSources.associateWith { SourcePaging(-1, hasMore = true) }
            _uiState.update {
                it.copy(
                    loading = false,
                    results = items,
                    activeKeyword = keyword,
                    paging = paging,
                    paginationFailed = failedSources.isNotEmpty(),
                    showNoResults = items.isEmpty() && paging.values.none { it.hasMore },
                    searchEpoch = it.searchEpoch + 1,
                )
            }
            if (items.isEmpty() && _uiState.value.hasMore) loadMore()
        }
    }

    /**
     * Appends the next page(s), skipping all-duplicate pages so each trigger makes progress. Aborts if a
     * newer search supersedes this one (tracked by [SearchUiState.activeKeyword] + [SearchUiState.searchEpoch]).
     */
    fun loadMore(retry: Boolean = false) {
        val snapshot = _uiState.value
        if (snapshot.loading || snapshot.loadingMore || !snapshot.hasMore || snapshot.activeKeyword.isBlank() ||
            (snapshot.paginationFailed && !retry)) return
        val baseKeyword = snapshot.activeKeyword
        val baseEpoch = snapshot.searchEpoch
        _uiState.update { it.copy(loadingMore = true, paginationFailed = false) }
        pageJob = viewModelScope.launch {
            fun superseded() = _uiState.value.let { it.activeKeyword != baseKeyword || it.searchEpoch != baseEpoch }
            var paging = snapshot.paging
            var addedAny = false
            var failed = false
            var attempts = 0
            while (!addedAny && attempts < MAX_PAGES_PER_LOAD && paging.values.any { it.hasMore } && !superseded()) {
                attempts++
                val nextPages = paging.filterValues { it.hasMore }.mapValues { (_, state) -> state.page + 1 }
                val fetched = fetchPages(baseKeyword, nextPages)
                failed = fetched.values.any { it.isFailure }
                if (fetched.values.none { it.isSuccess }) break
                // 失败的源保留原页码，下次触发重试
                paging = paging + pagingOf(fetched, nextPages)
                val incoming = matchingApps(orderedApps(fetched), baseKeyword, snapshot.exactSearch)
                // Dedup + commit under the staleness guard: a superseded search flips it, so its page is dropped.
                val before = _uiState.value
                if (before.activeKeyword != baseKeyword || before.searchEpoch != baseEpoch) break
                val resolved = mergeResults(before.results, incoming)
                addedAny = resolved !== before.results
                val committedPaging = paging
                _uiState.update { state ->
                    if (state.activeKeyword != baseKeyword || state.searchEpoch != baseEpoch) state
                    else state.copy(results = resolved, paging = committedPaging,
                        showNoResults = resolved.isEmpty() && committedPaging.values.none { it.hasMore })
                }
                if (failed) break
            }
            // 保留后续页和重试入口；单次最多扫描有限页，避免空页无限请求。
            _uiState.update { state ->
                when {
                    state.activeKeyword != baseKeyword || state.searchEpoch != baseEpoch -> state
                    else -> state.copy(loadingMore = false, paginationFailed = failed)
                }
            }
        }
    }

    /** 各源并发取指定页，单源异常收进 Result 交调用方判定。 */
    private suspend fun fetchPages(keyword: String, pages: Map<AppSource, Int>): Map<AppSource, Result<SearchPage>> =
        coroutineScope {
            pages.map { (source, page) ->
                source to async {
                    diagnoseSearchPage({ updatePrefs.searchDiagnostics.value }, source, page,
                        count = { it.items.size }) { searchSource(source, keyword, page) }
                }
            }.associate { (source, deferred) -> source to deferred.await() }
        }

    private suspend fun searchSource(source: AppSource, keyword: String, page: Int): SearchPage = when (source) {
        else -> sources.search(source, keyword, page)
    }

    /** 小米在前，让合并结果保持主源的相关性排序。 */
    private fun orderedApps(fetched: Map<AppSource, Result<SearchPage>>): List<MarketAppInfo> =
        AppSource.entries.flatMap { fetched[it]?.getOrNull()?.items.orEmpty() }

    private fun pagingOf(
        fetched: Map<AppSource, Result<SearchPage>>,
        pages: Map<AppSource, Int>,
    ): Map<AppSource, SourcePaging> = fetched.mapNotNull { (source, result) ->
        val page = result.getOrNull() ?: return@mapNotNull null
        source to SourcePaging(pages[source] ?: 0, page.hasMore)
    }.toMap()

    private fun firstError(fetched: Map<AppSource, Result<SearchPage>>): Throwable? =
        fetched.values.firstNotNullOfOrNull { it.exceptionOrNull() }

    /** 每个来源保留首选版本，同包的新来源与新版本均可从后续页补入。 */
    private suspend fun mergeResults(
        existing: List<SearchResultGroup>,
        incoming: List<MarketAppInfo>,
    ): List<SearchResultGroup> {
        if (incoming.isEmpty()) return existing
        val groups = existing.associateByTo(LinkedHashMap()) { it.app.packageName }
        val changed = linkedMapOf<String, MutableMap<String, MarketAppInfo>>()
        for (app in incoming) {
            val candidateId = app.searchCandidateId()
            val previous = changed[app.packageName]?.get(candidateId)
                ?: groups[app.packageName]?.candidates?.firstOrNull { it.app.searchCandidateId() == candidateId }?.app
            if (previous == null || searchCandidateOrder.compare(app, previous) < 0) {
                val candidates = changed.getOrPut(app.packageName) {
                    groups[app.packageName]?.candidates?.associateTo(linkedMapOf()) { it.app.searchCandidateId() to it.app }
                        ?: linkedMapOf()
                }
                candidates[candidateId] = app
            }
        }
        if (changed.isEmpty()) return existing
        val installed = packages.installedVersionCodes(changed.keys)
        for ((packageName, candidates) in changed) {
            val cachedCode = installed[packageName] ?: 0L
            // 缓存可能漏掉系统应用升级。每个包最多直查一次，再用同一个已装版本计算各来源的动作。
            val installedCode = if (cachedCode > 0 && candidates.values.any { it.versionCode > cachedCode }) {
                packages.freshInstalledVersionCode(packageName) ?: cachedCode
            } else cachedCode
            groups[packageName] = SearchResultGroup(candidates.values.sortedWith(searchCandidateOrder).map { app ->
                val resolved = app.copy(installedVersionCode = installedCode)
                SearchResultItem(resolved, searchActionKind(resolved, installedCode))
            })
        }
        return groups.values.toList()
    }

    private fun searchActionKind(app: MarketAppInfo, installedVersionCode: Long): AppActionKind =
        if (app.isReservation()) AppActionKind.RESERVE
        else if (installedVersionCode > 0L && app.isDownloadBlocked()) AppActionKind.OPEN
        else resolveActionKind(installedVersionCode, app.versionCode)

    fun removeHistory(keyword: String) {
        _uiState.update { it.copy(selectedHistory = null) }
        viewModelScope.launch {
            historyStore.remove(keyword)
            reloadHistory()
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            historyStore.clear()
            reloadHistory()
        }
    }

    fun onAction(item: SearchResultItem) {
        if (item.actionKind == AppActionKind.RESERVE) return
        if (item.actionKind == AppActionKind.OPEN) {
            // OPPO/三星/华为的 openLink 只是商店深链回退，不是已安装应用的启动目标
            val opened = if (item.app.source.capabilities.prefersOpenLinkLaunch) {
                packages.openLink(item.app.openLink) || packages.openApp(item.app.packageName)
            } else {
                packages.openApp(item.app.packageName) || packages.openLink(item.app.openLink)
            }
            if (!opened) {
                uiPlatform.showToast(item.app.displayName)
            }
            return
        }
        download(item.app, item.actionKind == AppActionKind.UPDATE)
    }

    fun download(app: MarketAppInfo, update: Boolean = false) {
        startDownload(app, update)
    }

    private fun startDownload(app: MarketAppInfo, update: Boolean) {
        if (app.isDownloadBlocked()) return
        if (!pendingDownloads.add(app.packageName)) return
        val keyword = _uiState.value.activeKeyword.ifBlank { _uiState.value.keyword }
        viewModelScope.launch {
            try {
                runCatchingCancellable {
                    if (update) {
                        sources.downloadUpdateMeta(app.source, app)
                    } else {
                        sources.downloadMeta(app.source, app, keyword)
                    }
                }
                    .onSuccess { downloads.start(it) }
                    .onFailure { uiPlatform.showToast(if (it is ReleaseAssetFilterException) strings.getString(Res.string.release_filter_no_match) else it.message ?: "Download failed") }
            } finally {
                pendingDownloads.remove(app.packageName)
            }
        }
    }

    fun installDownloaded(packageName: String) = downloads.install(packageName)
    fun cancelDownload(packageName: String) = downloads.cancel(packageName)
    fun clearDownload(packageName: String) = downloads.clear(packageName)

    private suspend fun reloadHistory() {
        val history = historyStore.load()
        _uiState.update { it.copy(history = history) }
    }
}
