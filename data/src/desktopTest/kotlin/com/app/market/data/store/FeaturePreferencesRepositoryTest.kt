package com.app.market.data.store

import com.app.market.data.local.*
import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.preference.FdroidMirror
import com.app.market.domain.model.update.UpdateSources
import com.app.market.domain.repository.MainTabId
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.test.*

class FeaturePreferencesRepositoryTest {
    @Test
    fun fdroidMirrorDefaultsToOfficialAndPersistsStableTokens() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val key = StringPreferenceKey("features", "fdroid_mirror")
            val repository = FeaturePreferencesRepositoryImpl(storage, scope)
            withTimeout(1_000) { repository.initialized.first { it } }
            assertEquals(FdroidMirror.OFFICIAL, repository.settings.value.fdroidMirror)
            assertNull(storage.read(key))
            for ((mirror, token) in listOf(FdroidMirror.TUNA to "tuna", FdroidMirror.NJU to "nju", FdroidMirror.OFFICIAL to "official")) {
                repository.setFdroidMirror(mirror)
                assertEquals(token, storage.read(key))
                withTimeout(1_000) { repository.settings.first { it.fdroidMirror == mirror } }
                val restored = FeaturePreferencesRepositoryImpl(storage, scope)
                withTimeout(1_000) { restored.initialized.first { it } }
                assertEquals(mirror, restored.settings.value.fdroidMirror)
            }
            repository.setFdroidMirror(FdroidMirror.NJU)
            withTimeout(1_000) { repository.settings.first { it.fdroidMirror == FdroidMirror.NJU } }
            storage.put(key, "future-mirror")
            withTimeout(1_000) { repository.settings.first { it.fdroidMirror == FdroidMirror.OFFICIAL } }
        } finally { scope.cancel() }
    }

    @Test
    fun githubMirrorDefaultsOffPersistsAndRejectsCredentials() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val repo = FeaturePreferencesRepositoryImpl(storage, scope)
            withTimeout(1_000) { repo.initialized.first { it } }
            assertEquals("", repo.settings.value.githubReleaseMirror)
            repo.setGithubReleaseMirror(" https://mirror.example/base/ ")
            val restored = FeaturePreferencesRepositoryImpl(storage, scope)
            withTimeout(1_000) { restored.initialized.first { it } }
            assertEquals("https://mirror.example/base", restored.settings.value.githubReleaseMirror)
            assertFailsWith<IllegalArgumentException> { repo.setGithubReleaseMirror("https://user@mirror.example") }
            assertEquals("https://mirror.example/base", restored.settings.value.githubReleaseMirror)
            repo.setGithubReleaseMirror("")
            assertEquals("", restored.settings.value.githubReleaseMirror)
        } finally { scope.cancel() }
    }

    @Test
    fun failedMigrationContinuesObservingAndRetriesOnNextInitialization() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val sources = StringPreferenceKey("features", "aggregate_sources")
            val migration = StringPreferenceKey("features", "aggregate_sources_migrations")
            val aggregate = BooleanPreferenceKey("features", "aggregate_updates")
            storage.put(sources, AppSource.XIAOMI.token)
            storage.put(aggregate, true)
            val failing = object : PreferencesDataSource by storage {
                override suspend fun put(key: StringPreferenceKey, value: String) {
                    update(key.namespace, PreferenceChanges(strings = mapOf(key to value)))
                }
                override suspend fun update(namespace: String, changes: PreferenceChanges) {
                    if (sources in changes.strings) error("migration write failed")
                    storage.update(namespace, changes)
                }
            }
            val repository = FeaturePreferencesRepositoryImpl(failing, scope)
            withTimeout(1_000) { repository.initialized.first { it } }
            assertTrue(repository.settings.value.aggregateUpdates)
            assertEquals(listOf(AppSource.XIAOMI), repository.settings.value.aggregateSourceOrder)
            assertNull(storage.observe(migration).value)
            storage.put(aggregate, false)
            assertFalse(repository.settings.value.aggregateUpdates)

            val retried = FeaturePreferencesRepositoryImpl(storage, scope)
            withTimeout(1_000) { retried.initialized.first { it } }
            assertEquals(listOf(AppSource.XIAOMI, AppSource.WANDOUJIA), retried.settings.value.aggregateSourceOrder)
            assertEquals("wandoujia-updates", storage.observe(migration).value)
        } finally { scope.cancel() }
    }

    @Test
    fun failedFirstObservationUnblocksInitializationWithDefaults() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val failing = object : PreferencesDataSource by storage {
                override fun observe(key: BooleanPreferenceKey): Flow<Boolean> =
                    if (key.name == "aggregate_updates") flow { error("observation failed") }
                    else storage.observe(key)
            }
            val repository = FeaturePreferencesRepositoryImpl(failing, scope)
            withTimeout(1_000) { repository.initialized.first { it } }
            assertEquals(com.app.market.domain.repository.FeaturePreferences(), repository.settings.value)
        } finally { scope.cancel() }
    }

    @Test
    fun cancellationDuringMigrationOrObservationDoesNotInitialize() = runBlocking {
        for (cancelDuringMigration in listOf(true, false)) {
            val job = SupervisorJob()
            val scope = CoroutineScope(job + Dispatchers.Unconfined)
            try {
                val storage = FeatureMemoryPreferences()
                val cancelling = object : PreferencesDataSource by storage {
                    override suspend fun read(key: StringPreferenceKey): String? {
                        if (cancelDuringMigration) throw CancellationException("migration cancelled")
                        return storage.read(key)
                    }
                    override fun observe(key: BooleanPreferenceKey): Flow<Boolean> =
                        if (!cancelDuringMigration && key.name == "aggregate_updates") {
                            flow { throw CancellationException("observation cancelled") }
                        } else storage.observe(key)
                }
                val repository = FeaturePreferencesRepositoryImpl(cancelling, scope)
                assertFalse(repository.initialized.value)
                assertTrue(job.children.none())
            } finally { scope.cancel() }
        }
    }

    @Test
    fun downloadsVisibilityPersistsAndAllTabsCannotBeHidden() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val key = StringPreferenceKey("features", "hidden_main_tabs")
            val repository = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(emptySet(), repository.settings.value.hiddenMainTabs)
            repository.setHiddenMainTabs(setOf(MainTabId.DOWNLOADS, MainTabId.SEARCH))
            assertEquals("search,downloads", storage.observe(key).value)
            val restored = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(setOf(MainTabId.SEARCH, MainTabId.DOWNLOADS), restored.settings.value.hiddenMainTabs)
            assertFailsWith<IllegalArgumentException> { repository.setHiddenMainTabs(MainTabId.Configurable.toSet()) }
            assertEquals(setOf(MainTabId.SEARCH, MainTabId.DOWNLOADS), restored.settings.value.hiddenMainTabs)
            repository.setHiddenMainTabs(emptySet())
            assertEquals(emptySet(), restored.settings.value.hiddenMainTabs)
        } finally { scope.cancel() }
    }

    @Test
    fun aggregateSourceTimeoutDefaultsPersistsAndConstrainsValues() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val key = StringPreferenceKey("features", "aggregate_source_timeout_seconds")
            val repository = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(90, repository.settings.value.aggregateSourceTimeoutSeconds)
            for (seconds in listOf(15, 90, 300)) {
                repository.setAggregateSourceTimeoutSeconds(seconds)
                assertEquals(seconds.toString(), storage.observe(key).value)
                assertEquals(seconds, repository.settings.value.aggregateSourceTimeoutSeconds)
                assertEquals(seconds, FeaturePreferencesRepositoryImpl(storage, scope).settings.value.aggregateSourceTimeoutSeconds)
            }
            repository.setAggregateSourceTimeoutSeconds(Int.MIN_VALUE)
            assertEquals("15", storage.observe(key).value)
            assertEquals(15, repository.settings.value.aggregateSourceTimeoutSeconds)
            repository.setAggregateSourceTimeoutSeconds(Int.MAX_VALUE)
            assertEquals("300", storage.observe(key).value)
            assertEquals(300, repository.settings.value.aggregateSourceTimeoutSeconds)

            storage.put(key, "14")
            assertEquals(15, repository.settings.value.aggregateSourceTimeoutSeconds)
            storage.put(key, "301")
            assertEquals(300, repository.settings.value.aggregateSourceTimeoutSeconds)
            storage.put(key, "invalid")
            assertEquals(90, repository.settings.value.aggregateSourceTimeoutSeconds)
            storage.put(key, "999999999999999999999")
            assertEquals(90, repository.settings.value.aggregateSourceTimeoutSeconds)
        } finally { scope.cancel() }
    }

    @Test
    fun categorySourcesPersistIndependentlyAndValidateWrites() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val repository = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(AppSource.XIAOMI, repository.settings.value.appCategorySource)
            assertEquals(AppSource.XIAOMI, repository.settings.value.gameCategorySource)
            for (source in listOf(AppSource.XIAOMI, AppSource.HUAWEI, AppSource.OPPO)) {
                repository.setCategorySource(AppCategory.APPS, source)
                assertEquals(source, repository.settings.value.appCategorySource)
            }
            for (source in listOf(AppSource.XIAOMI, AppSource.HUAWEI, AppSource.OPPO, AppSource.TAPTAP)) {
                repository.setCategorySource(AppCategory.GAMES, source)
                assertEquals(source, repository.settings.value.gameCategorySource)
            }
            assertFailsWith<IllegalArgumentException> { repository.setCategorySource(AppCategory.APPS, AppSource.TAPTAP) }
            assertFailsWith<IllegalArgumentException> { repository.setCategorySource(AppCategory.GAMES, AppSource.VIVO) }
            val restored = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(AppSource.OPPO, restored.settings.value.appCategorySource)
            assertEquals(AppSource.TAPTAP, restored.settings.value.gameCategorySource)
            restored.setCategorySource(AppCategory.APPS, AppSource.HUAWEI)
            assertEquals(AppSource.TAPTAP, restored.settings.value.gameCategorySource)
        } finally { scope.cancel() }
    }

    @Test
    fun invalidStoredCategorySourcesFallBackIndependently() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val apps = StringPreferenceKey("features", "app_category_source")
            val games = StringPreferenceKey("features", "game_category_source")
            storage.put(apps, AppSource.TAPTAP.token)
            storage.put(games, AppSource.HUAWEI.token)
            val repository = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(AppSource.XIAOMI, repository.settings.value.appCategorySource)
            assertEquals(AppSource.HUAWEI, repository.settings.value.gameCategorySource)
            storage.put(apps, AppSource.OPPO.token)
            storage.put(games, "unknown-source")
            assertEquals(AppSource.OPPO, repository.settings.value.appCategorySource)
            assertEquals(AppSource.XIAOMI, repository.settings.value.gameCategorySource)
            storage.put(games, AppSource.VIVO.token)
            assertEquals(AppSource.XIAOMI, FeaturePreferencesRepositoryImpl(storage, scope).settings.value.gameCategorySource)
        } finally { scope.cancel() }
    }

    @Test
    fun independentSourcesPersistAndInvalidCommentSourceFallsBack() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val first = FeaturePreferencesRepositoryImpl(storage, scope)
            assertTrue(first.settings.value.showRecommendationUpdates)
            first.setAggregateUpdates(true)
            first.setCommentSource(AppSource.KUAIBAO)
            first.setRecommendationSource(AppSource.VIVO)
            first.setIncludePrereleaseUpdates(true)
            first.setOnlyUnmeteredDownloads(true)
            first.setShowRecommendationUpdates(false)
            first.setAggregateSources(setOf(AppSource.COOLAPK, AppSource.GITHUB))
            first.setPreferredUpdateSource("com.example.one", AppSource.GITHUB)
            first.setPreferredUpdateSource("com.example.two", AppSource.COOLAPK)
            val restored = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(first.settings.value, restored.settings.value)
            assertTrue(restored.settings.value.aggregateUpdates)
            assertTrue(restored.settings.value.includePrereleaseUpdates)
            assertTrue(restored.settings.value.onlyUnmeteredDownloads)
            assertFalse(restored.settings.value.showRecommendationUpdates)
            restored.setShowRecommendationUpdates(true)
            assertTrue(restored.settings.value.showRecommendationUpdates)
            assertEquals(setOf(AppSource.COOLAPK, AppSource.GITHUB), restored.settings.value.aggregateSources)
            assertEquals(mapOf("com.example.one" to AppSource.GITHUB, "com.example.two" to AppSource.COOLAPK), restored.settings.value.preferredUpdateSources)
            restored.setPreferredUpdateSource("com.example.one", null)
            assertEquals(mapOf("com.example.two" to AppSource.COOLAPK), restored.settings.value.preferredUpdateSources)
            assertFailsWith<IllegalArgumentException> { first.setAggregateSources(emptySet()) }
            assertEquals(AppSource.KUAIBAO, restored.settings.value.commentSource)
            assertEquals(AppSource.VIVO, restored.settings.value.recommendationSource)
            storage.put(StringPreferenceKey("features", "comment_source"), "github")
            assertNull(restored.settings.value.commentSource)
            assertEquals(AppSource.VIVO, restored.settings.value.recommendationSource)
        } finally { scope.cancel() }
    }

    @Test
    fun newlySupportedSourceIsAddedOnceAndUncheckingSticks() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val sourcesKey = StringPreferenceKey("features", "aggregate_sources")
            // 模拟老版本存储：用户只勾选了小米与酷安，还没有执行过任何来源补齐迁移。
            storage.put(sourcesKey, "${AppSource.XIAOMI.token},${AppSource.COOLAPK.token}")
            val first = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(
                listOf(AppSource.XIAOMI, AppSource.COOLAPK, AppSource.WANDOUJIA),
                first.settings.value.aggregateSourceOrder,
            )
            // 用户取消勾选新增来源后必须保持取消状态，不能被迁移逻辑反复补回。
            first.setAggregateSourceOrder(listOf(AppSource.XIAOMI, AppSource.COOLAPK))
            val second = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(listOf(AppSource.XIAOMI, AppSource.COOLAPK), second.settings.value.aggregateSourceOrder)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun migrationDoesNotRestoreOtherUncheckedSources() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val sourcesKey = StringPreferenceKey("features", "aggregate_sources")
            // 用户此前主动只留了小米：除豌豆荚（本次新开放）外的其它来源都应保持未勾选。
            storage.put(sourcesKey, AppSource.XIAOMI.token)
            val repository = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(
                listOf(AppSource.XIAOMI, AppSource.WANDOUJIA),
                repository.settings.value.aggregateSourceOrder,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun completedMigrationIsNotAppliedTwice() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            val sourcesKey = StringPreferenceKey("features", "aggregate_sources")
            val migrationKey = StringPreferenceKey("features", "aggregate_sources_migrations")
            storage.put(sourcesKey, AppSource.XIAOMI.token)
            storage.put(migrationKey, "wandoujia-updates")
            val repository = FeaturePreferencesRepositoryImpl(storage, scope)
            // 迁移已执行过：即使旧 CSV 里没有豌豆荚，也不再补回。
            assertEquals(listOf(AppSource.XIAOMI), repository.settings.value.aggregateSourceOrder)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun untouchedSourcesKeepDefaultFullSet() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            // 从未调整过来源：迁移不应写入存储，继续走默认全集。
            val repository = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(UpdateSources, repository.settings.value.aggregateSourceOrder)
            assertNull(storage.observe(StringPreferenceKey("features", "aggregate_sources")).value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun legacyTodaySourceIsUsedUntilRecommendationSourceIsSelected() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storage = FeatureMemoryPreferences()
            storage.put(StringPreferenceKey("update_preferences", "today_source"), "oppo")
            val repository = FeaturePreferencesRepositoryImpl(storage, scope)
            assertEquals(AppSource.OPPO, repository.settings.value.recommendationSource)
            repository.setRecommendationSource(AppSource.KUAIBAO)
            storage.put(StringPreferenceKey("update_preferences", "today_source"), "vivo")
            assertEquals(AppSource.KUAIBAO, repository.settings.value.recommendationSource)
            assertEquals(AppSource.KUAIBAO, FeaturePreferencesRepositoryImpl(storage, scope).settings.value.recommendationSource)
        } finally { scope.cancel() }
    }
}

private class FeatureMemoryPreferences : PreferencesDataSource {
    private val strings = mutableMapOf<StringPreferenceKey, MutableStateFlow<String?>>()
    private val booleans = mutableMapOf<BooleanPreferenceKey, MutableStateFlow<Boolean>>()
    override fun observe(key: StringPreferenceKey) = strings.getOrPut(key) { MutableStateFlow(null) }
    override fun observe(key: BooleanPreferenceKey) = booleans.getOrPut(key) { MutableStateFlow(key.default) }
    override suspend fun update(namespace: String, changes: PreferenceChanges) {
        changes.strings.forEach { (key, value) -> observe(key).value = value }
        changes.booleans.forEach { (key, value) -> observe(key).value = value ?: key.default }
    }
}
