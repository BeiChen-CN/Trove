package com.app.market.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.market.domain.model.market.GithubReadme
import com.app.market.domain.model.market.GithubRelease
import com.app.market.domain.model.market.GithubReleasePage
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.repository.DownloadRepository
import com.app.market.domain.repository.GithubRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class GithubRepositoryUiState(
    val readme: GithubReadme? = null,
    val readmeLoading: Boolean = true,
    val readmeFailed: Boolean = false,
    val releases: List<GithubRelease> = emptyList(),
    val nextReleasePage: Int? = 0,
    val releasesLoading: Boolean = false,
    val releasesFailed: Boolean = false,
    val cachedReleasePages: Boolean = false,
    val pendingDownloads: Set<Long> = emptySet(),
    val failedDownloads: Set<Long> = emptySet(),
)

class GithubRepositoryViewModel(
    private val repository: GithubRepository,
    private val downloads: DownloadRepository,
) : ViewModel() {
    private val state = MutableStateFlow(GithubRepositoryUiState())
    internal val uiState = state.asStateFlow()
    private var started = false
    private var readmeRequested = false
    private val releasePages = mutableMapOf<Int, GithubReleasePage>()
    private val cachedPages = mutableSetOf<Int>()
    private var failedPage: Int? = null

    fun load(app: MarketAppInfo) {
        if (started) return
        started = true
        loadReadme(app)
        loadMore(app)
    }

    fun loadReadme(app: MarketAppInfo) {
        if (readmeRequested) return
        readmeRequested = true
        state.update { it.copy(readmeLoading = true, readmeFailed = false) }
        viewModelScope.launch {
            try {
                if (state.value.readme == null) {
                    runCatchingCancellable { repository.cachedReadme(app) }.getOrNull()?.let { cached ->
                        state.update { it.copy(readme = cached) }
                    }
                }
                runCatchingCancellable { repository.readme(app) }
                    .onSuccess { readme -> state.update { it.copy(readme = readme) } }
                    .onFailure { state.update { it.copy(readmeFailed = true) } }
            } finally {
                readmeRequested = false
                state.update { it.copy(readmeLoading = false) }
            }
        }
    }

    fun loadMore(app: MarketAppInfo) {
        val page = state.value.nextReleasePage ?: return
        loadReleasePage(app, page)
    }

    fun retryReleases(app: MarketAppInfo) {
        val page = cachedPages.minOrNull() ?: failedPage ?: return
        loadReleasePage(app, page)
    }

    private fun loadReleasePage(app: MarketAppInfo, page: Int) {
        if (state.value.releasesLoading) return
        state.update { it.copy(releasesLoading = true, releasesFailed = false) }
        viewModelScope.launch {
            try {
                if (page !in releasePages) {
                    runCatchingCancellable { repository.cachedReleases(app, page) }.getOrNull()?.let { cached ->
                        releasePages[page] = cached
                        cachedPages += page
                        publishReleases()
                    }
                }
                runCatchingCancellable { repository.releases(app, page) }
                    .onSuccess { result ->
                        // 刷新早于当前末页的页面时，后续分页可能已经变动。
                        releasePages.keys.removeAll { it > page }
                        cachedPages.removeAll { it >= page }
                        releasePages[page] = result
                        failedPage = null
                        publishReleases()
                    }
                    .onFailure {
                        failedPage = page
                        state.update {
                            it.copy(releasesFailed = true, nextReleasePage = it.nextReleasePage?.takeIf { next -> next > page })
                        }
                    }
            } finally {
                state.update { it.copy(releasesLoading = false) }
            }
        }
    }

    private fun publishReleases() {
        val lastPage = releasePages.keys.maxOrNull() ?: return
        state.update {
            it.copy(
                releases = releasePages.entries.sortedBy { page -> page.key }
                    .flatMap { page -> page.value.releases }.distinctBy(GithubRelease::id),
                nextReleasePage = releasePages.getValue(lastPage).nextPage?.takeIf { next -> next > lastPage },
                cachedReleasePages = cachedPages.isNotEmpty(),
            )
        }
    }

    fun download(app: MarketAppInfo, release: GithubRelease, assetName: String? = null) {
        if ((assetName == null && !release.hasApk) || release.id in state.value.pendingDownloads) return
        state.update {
            it.copy(
                pendingDownloads = it.pendingDownloads + release.id,
                failedDownloads = it.failedDownloads - release.id,
            )
        }
        viewModelScope.launch {
            try {
                runCatchingCancellable {
                    val meta = repository.downloadMeta(app, release, assetName)
                    downloads.start(meta, installAfterDownload = false)
                }.onFailure { state.update { it.copy(failedDownloads = it.failedDownloads + release.id) } }
            } finally {
                state.update { it.copy(pendingDownloads = it.pendingDownloads - release.id) }
            }
        }
    }
}
