package com.app.market.viewmodel

import com.app.market.domain.exception.GithubRankingRateLimitException
import com.app.market.domain.model.download.DownloadState
import com.app.market.domain.model.market.*
import com.app.market.domain.repository.*
import com.app.market.platform.ImageSaveResult
import com.app.market.platform.UiPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.*
import kotlinx.coroutines.withContext
import java.lang.reflect.Proxy
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class CategoryViewModelTest {
    @Test
    fun categoriesKeepIndependentSourcesAndResults() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val prefs = CategoryPreferences()
            prefs.setCategorySource(AppCategory.APPS, AppSource.OPPO)
            prefs.setCategorySource(AppCategory.GAMES, AppSource.TAPTAP)
            val sources = CategorySources()
            val vm = model(sources, prefs)
            advanceUntilIdle()
            vm.ensureLoaded(AppCategory.APPS)
            vm.ensureLoaded(AppCategory.GAMES)
            advanceUntilIdle()

            assertEquals(AppSource.OPPO, vm.state(AppCategory.APPS).source)
            assertEquals(AppSource.TAPTAP, vm.state(AppCategory.GAMES).source)
            assertEquals(AppSource.OPPO, vm.state(AppCategory.APPS).items.single().app.source)
            assertEquals(AppSource.TAPTAP, vm.state(AppCategory.GAMES).items.single().app.source)
            val gameState = vm.state(AppCategory.GAMES)
            vm.selectSource(AppCategory.APPS, AppSource.XIAOMI)
            advanceUntilIdle()
            assertEquals(AppSource.XIAOMI, prefs.settings.value.appCategorySource)
            assertEquals(AppSource.TAPTAP, prefs.settings.value.gameCategorySource)
            assertEquals(gameState, vm.state(AppCategory.GAMES))
            assertEquals(AppSource.XIAOMI, vm.state(AppCategory.APPS).items.single().app.source)
            assertEquals(1, sources.requests.count { it.category == AppCategory.GAMES })
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun switchingSourceCancelsOldRequestAndDiscardsLateResult() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val prefs = CategoryPreferences()
            val sources = CategorySources().apply { oldRequest = CompletableDeferred() }
            val vm = model(sources, prefs)
            advanceUntilIdle()
            vm.ensureLoaded(AppCategory.APPS)
            runCurrent()
            assertTrue(vm.state(AppCategory.APPS).loading)
            assertEquals(AppSource.XIAOMI, sources.requests.single().source)

            vm.selectSource(AppCategory.APPS, AppSource.OPPO)
            runCurrent()
            assertTrue(sources.oldCancelled)
            assertEquals(AppSource.OPPO, vm.state(AppCategory.APPS).items.single().app.source)
            sources.oldRequest!!.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf(AppSource.XIAOMI, AppSource.OPPO), sources.requests.map { it.source })
            assertEquals(AppSource.OPPO, vm.state(AppCategory.APPS).source)
            assertEquals(AppSource.OPPO, vm.state(AppCategory.APPS).items.single().app.source)
            assertFalse(vm.state(AppCategory.APPS).loading)
            assertFalse(vm.state(AppCategory.APPS).failed)
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun sourceChangeResetsOptionsAndSelection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val prefs = CategoryPreferences()
            prefs.setCategorySource(AppCategory.GAMES, AppSource.OPPO)
            val sources = CategorySources()
            val vm = model(sources, prefs)
            advanceUntilIdle()
            vm.ensureLoaded(AppCategory.GAMES)
            advanceUntilIdle()
            assertEquals(listOf("oppo-first", "oppo-second"), vm.state(AppCategory.GAMES).options.map { it.id })
            assertEquals("oppo-first", vm.state(AppCategory.GAMES).selectedOptionId)
            vm.selectOption(AppCategory.GAMES, "oppo-second")
            advanceUntilIdle()
            assertEquals("oppo-second", sources.requests.last().option)

            vm.selectSource(AppCategory.GAMES, AppSource.TAPTAP)
            val reset = vm.state(AppCategory.GAMES)
            assertTrue(reset.options.isEmpty())
            assertNull(reset.selectedOptionId)
            assertFalse(reset.optionsLoaded)
            advanceUntilIdle()
            val state = vm.state(AppCategory.GAMES)
            assertEquals(listOf("taptap-first", "taptap-second"), state.options.map { it.id })
            assertEquals("taptap-first", state.selectedOptionId)
            assertTrue(state.optionsLoaded)
            assertEquals(Request(AppSource.TAPTAP, AppCategory.GAMES, "taptap-first", 0), sources.requests.last())
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun paginationAppendsUniqueItemsAndStopsAtEnd() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val prefs = CategoryPreferences()
            prefs.setCategorySource(AppCategory.APPS, AppSource.OPPO)
            val sources = CategorySources().apply { paginated = true }
            val vm = model(sources, prefs)
            advanceUntilIdle()
            vm.ensureLoaded(AppCategory.APPS)
            advanceUntilIdle()
            assertTrue(vm.state(AppCategory.APPS).hasMore)
            vm.loadMore(AppCategory.APPS)
            advanceUntilIdle()
            assertEquals(listOf("first", "second"), vm.state(AppCategory.APPS).items.map { it.app.packageName })
            assertFalse(vm.state(AppCategory.APPS).hasMore)
            assertFalse(vm.state(AppCategory.APPS).loadingMore)
            vm.loadMore(AppCategory.APPS)
            advanceUntilIdle()
            assertEquals(listOf(0, 1), sources.requests.map { it.page })
            assertEquals(listOf("oppo-first", "oppo-first"), sources.requests.map { it.option })
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun githubPrefetchIsSilentAndOnlyWarmsConfiguredCategoriesAndTheNextPage() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val prefs = CategoryPreferences()
            val sources = CategorySources()
            val vm = model(sources, prefs)
            advanceUntilIdle()
            assertTrue(sources.prefetched.isEmpty())
            sources.prefetchError = GithubRankingRateLimitException()
            prefs.setCategorySource(AppCategory.APPS, AppSource.GITHUB)
            advanceUntilIdle()
            assertEquals(listOf(RankingRequest(AppCategory.APPS, 0)), sources.prefetched)
            assertFalse(vm.state(AppCategory.APPS).failed)
            assertTrue(vm.state(AppCategory.APPS).ranking.isEmpty())
            vm.ensureLoaded(AppCategory.APPS)
            advanceUntilIdle()
            assertEquals(listOf("owner/item0"), vm.state(AppCategory.APPS).ranking.map { it.repository })
            assertFalse(vm.state(AppCategory.APPS).failed)
            assertEquals(RankingRequest(AppCategory.APPS, 1), sources.prefetched.last())
            vm.loadMore(AppCategory.APPS)
            advanceUntilIdle()
            assertEquals(listOf("owner/item0", "owner/item1"), vm.state(AppCategory.APPS).ranking.map { it.repository })
            assertFalse(vm.state(AppCategory.APPS).hasMore)
            assertEquals(2, sources.prefetched.size)
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun changingGithubFiltersAndSourceCancelsObsoletePrefetch() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val prefs = CategoryPreferences()
            prefs.setCategorySource(AppCategory.GAMES, AppSource.GITHUB)
            val sources = CategorySources().apply { holdPrefetch = true }
            val vm = model(sources, prefs)
            vm.ensureLoaded(AppCategory.GAMES)
            advanceUntilIdle()
            val original = RankingRequest(AppCategory.GAMES, 1)
            assertEquals(listOf(original), sources.prefetched)
            vm.sortGithubRanking(AppCategory.GAMES, recentlyUpdated = true, minStars = 1000)
            advanceUntilIdle()
            val filtered = RankingRequest(AppCategory.GAMES, 1, recentlyUpdated = true, minStars = 1000)
            assertEquals(listOf(original), sources.cancelled)
            assertEquals(filtered, sources.prefetched.last())
            assertEquals(filtered.copy(page = 0), sources.rankings.last())
            vm.selectSource(AppCategory.GAMES, AppSource.OPPO)
            advanceUntilIdle()
            assertEquals(listOf(original, filtered), sources.cancelled)
            assertEquals(AppSource.OPPO, vm.state(AppCategory.GAMES).source)
            assertTrue(vm.state(AppCategory.GAMES).ranking.isEmpty())
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun githubRefreshBypassesCacheKeepsRowsOnFailureAndRetriesFirstPage() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val prefs = CategoryPreferences()
            prefs.setCategorySource(AppCategory.APPS, AppSource.GITHUB)
            val sources = CategorySources()
            val vm = model(sources, prefs)
            vm.ensureLoaded(AppCategory.APPS)
            advanceUntilIdle()
            vm.loadMore(AppCategory.APPS)
            advanceUntilIdle()
            val previous = vm.state(AppCategory.APPS).ranking
            sources.rankingError = GithubRankingRateLimitException()
            vm.refresh(AppCategory.APPS)
            advanceUntilIdle()
            assertEquals(RankingRequest(AppCategory.APPS, 0, refresh = true), sources.rankings.last())
            assertEquals(previous, vm.state(AppCategory.APPS).ranking)
            assertTrue(vm.state(AppCategory.APPS).rankingRateLimited)
            assertTrue(vm.state(AppCategory.APPS).failed)
            sources.rankingError = null
            vm.retry(AppCategory.APPS)
            advanceUntilIdle()
            assertEquals(0, sources.rankings.last().page)
            assertFalse(vm.state(AppCategory.APPS).rankingRateLimited)
            assertFalse(vm.state(AppCategory.APPS).failed)
            assertEquals("owner/item0", vm.state(AppCategory.APPS).ranking.single().repository)
        } finally { Dispatchers.resetMain() }
    }

    private fun model(sources: CategorySources, prefs: CategoryPreferences): CategoryViewModel {
        val packages = proxy<PackageRepository> { name ->
            when (name) {
                "installedVersionCodes" -> emptyMap<String, Long>()
                else -> error("Unexpected PackageRepository call: $name")
            }
        }
        val downloads = proxy<DownloadRepository> { name ->
            when (name) {
                "getStates" -> MutableStateFlow(emptyMap<String, DownloadState>())
                else -> error("Unexpected DownloadRepository call: $name")
            }
        }
        return CategoryViewModel(sources, packages, downloads, CategoryTestUi, prefs)
    }

    private fun CategoryViewModel.state(category: AppCategory) = states.value.getValue(category)
}

private class CategoryPreferences(
    private val delegate: TestFeaturePreferences = TestFeaturePreferences(),
) : FeaturePreferencesRepository by delegate {
    override suspend fun setCategorySource(category: AppCategory, source: AppSource) {
        delegate.settings.update {
            if (category == AppCategory.APPS) it.copy(appCategorySource = source)
            else it.copy(gameCategorySource = source)
        }
    }
}

private data class Request(val source: AppSource, val category: AppCategory, val option: String?, val page: Int)

private data class RankingRequest(
    val category: AppCategory, val page: Int, val recentlyUpdated: Boolean = false, val minStars: Long = 0, val refresh: Boolean = false,
)

private class CategorySources : MarketSourceRepository by proxy({ name -> error("Unexpected MarketSourceRepository call: $name") }) {
    val requests = mutableListOf<Request>()
    var oldRequest: CompletableDeferred<Unit>? = null
    var oldCancelled = false
    var paginated = false
    val rankings = mutableListOf<RankingRequest>()
    val prefetched = mutableListOf<RankingRequest>()
    val cancelled = mutableListOf<RankingRequest>()
    var holdPrefetch = false
    var prefetchError: Exception? = null
    var rankingError: Exception? = null

    override suspend fun githubRanking(
        category: AppCategory, page: Int, recentlyUpdated: Boolean, minStars: Long, refresh: Boolean,
    ): GithubRankingPage {
        rankings += RankingRequest(category, page, recentlyUpdated, minStars, refresh)
        rankingError?.let { throw it }
        return GithubRankingPage(listOf(GithubRankingEntry("owner/item$page", "item$page", "", 10000)), hasMore = page == 0)
    }

    override suspend fun prefetchGithubRanking(category: AppCategory, page: Int, recentlyUpdated: Boolean, minStars: Long) {
        val request = RankingRequest(category, page, recentlyUpdated, minStars)
        prefetched += request
        prefetchError?.let { throw it }
        if (holdPrefetch) try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            cancelled += request
        }
    }

    override suspend fun categoryOptions(source: AppSource, category: AppCategory): List<CategoryOption> =
        listOf(CategoryOption("${source.name.lowercase()}-first", "First"), CategoryOption("${source.name.lowercase()}-second", "Second"))

    override suspend fun categoryApps(source: AppSource, category: AppCategory, subCategory: AppSubCategory,
        gameSubCategory: GameSubCategory, page: Int): SearchPage = fetch(source, category, null, page)

    override suspend fun browseCategory(source: AppSource, category: AppCategory, optionId: String?, page: Int): SearchPage =
        fetch(source, category, optionId, page)

    private suspend fun fetch(source: AppSource, category: AppCategory, option: String?, page: Int): SearchPage {
        requests += Request(source, category, option, page)
        if (source == AppSource.XIAOMI && oldRequest != null) {
            try {
                oldRequest!!.await()
            } catch (e: CancellationException) {
                oldCancelled = true
                withContext(NonCancellable) { oldRequest!!.await() }
            }
        }
        val names = if (paginated && page == 1) listOf("first", "second") else listOf("first")
        return SearchPage(names.map { name ->
            MarketAppInfo(1, name, name, "", "1", 1, "", 0, ratingScore = 0.0, source = source)
        }, hasMore = paginated && page == 0)
    }
}

private inline fun <reified T> proxy(crossinline call: (String) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> call(method.name) } as T

private object CategoryTestUi : UiPlatform {
    override val packageInstallationSupported = false
    override fun showToast(message: String) = Unit
    override fun openAppSettings() = false
    override fun openUnknownSourcesSettings() = false
    override fun requestInstalledAppsPermission(onResult: (Boolean) -> Unit) = false
    override fun requestPostNotificationsPermission(onResult: () -> Unit) = false
    override suspend fun saveImageToPictures(url: String, fileName: String) = ImageSaveResult.Unsupported
}
