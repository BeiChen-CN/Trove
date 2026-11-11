package com.app.market.data.repository

import com.app.market.data.local.BooleanPreferenceKey
import com.app.market.data.local.PreferenceChanges
import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.local.StringPreferenceKey
import com.app.market.data.remote.releases.ReleaseApi
import com.app.market.data.remote.releases.ReleaseApkIdentity
import com.app.market.data.remote.releases.ReleaseApkInspector
import com.app.market.data.store.IncludePrereleaseUpdatesKey
import com.app.market.domain.exception.MarketException
import com.app.market.domain.exception.ReleaseAssetFilterException
import com.app.market.domain.model.installed.InstalledPackage
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateStatus
import com.app.market.domain.repository.InstalledPackagesRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ReleaseSourceRepositoryTest {
    @Test
    fun mirrorAffectsInspectionAndCachedDownloadWithoutChangingHash() = runBlocking {
        val asset = "https://github.com/owner/app/releases/download/v1/app.apk"
        val hash = "a".repeat(64)
        val client = HttpClient(MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/repos/owner/app" -> "{}"
                "/repos/owner/app/releases" -> """[{"assets":[{"name":"app.apk","browser_download_url":"$asset","digest":"sha256:$hash"}]}]"""
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val prefs = ReleaseTestPreferences()
        val mirror = com.app.market.data.remote.releases.GithubReleaseMirror(prefs)
        val seen = mutableListOf<String>()
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity {
                seen += url
                return ReleaseApkIdentity("com.example.app", "1", 1, 123)
            }
        }
        try {
            val key = StringPreferenceKey("features", "github_release_mirror")
            prefs.put(key, "https://mirror.example")
            val repo = ReleaseSourceRepository(ReleaseApi(client), inspector, prefs, InstalledPackagesRepository { emptyList() }, mirror = mirror)
            val app = repo.search(AppSource.GITHUB, "owner/app", 0).items.single()
            assertEquals("https://mirror.example/$asset", seen.single())
            val meta = repo.downloadMeta(AppSource.GITHUB, app)
            assertTrue(seen.all { it == "https://mirror.example/$asset" })
            assertEquals(seen.last(), meta.url)
            assertEquals(meta.url, meta.parts.single().url)
            assertEquals(hash, meta.parts.single().hash)
            val inspections = seen.size
            prefs.put(key, "https://next.example")
            assertEquals("https://next.example/$asset", repo.downloadMeta(AppSource.GITHUB, app).url)
            prefs.put(key, "")
            assertEquals(asset, repo.downloadMeta(AppSource.GITHUB, app).url)
            assertEquals(inspections, seen.size)
        } finally { client.close() }
    }

    @Test
    fun selfUpdateInspectsWithMirrorAndResolvesAgainAtDownload() = runBlocking {
        val asset = "https://github.com/owner/app/releases/download/v1/app.apk"
        val client = HttpClient(MockEngine {
            respond("""{"tag_name":"v1","assets":[{"name":"app.apk","browser_download_url":"$asset","size":123}]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val prefs = ReleaseTestPreferences()
        val key = StringPreferenceKey("features", "github_release_mirror")
        val seen = mutableListOf<String>()
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity {
                seen += url
                return ReleaseApkIdentity("com.app.market", "1", 1, size)
            }
        }
        try {
            prefs.put(key, "https://mirror.example")
            val repo = AppUpdateRepositoryImpl(client, inspector, com.app.market.data.remote.releases.GithubReleaseMirror(prefs))
            val info = repo.latest()!!
            assertEquals("https://mirror.example/$asset", seen.single())
            assertEquals(asset, info.downloadUrl)
            prefs.put(key, "https://next.example")
            assertEquals("https://next.example/$asset", repo.resolveDownloadUrl(info.downloadUrl))
            prefs.put(key, "")
            assertEquals(asset, repo.resolveDownloadUrl(info.downloadUrl))
        } finally { client.close() }
    }

    @Test
    fun filenameFilterPersistsAcrossSearchDetailDownloadAndUpdates() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/repos/owner/app" -> "{}"
                "/repos/owner/app/releases" -> """[{"assets":[
                    {"name":"universal.apk","browser_download_url":"https://example.test/universal.apk"},
                    {"name":"special.apk","browser_download_url":"https://example.test/special.apk"},
                    {"name":"special-other.apk","browser_download_url":"https://example.test/special-other.apk"}
                ]}]"""
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val preferences = ReleaseTestPreferences()
        val packages = InstalledPackagesRepository { listOf(InstalledPackage("com.example.app", versionCode = 1, isSystemApp = false, versionName = "1")) }
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity =
                ReleaseApkIdentity(if (url.contains("other")) "com.example.other" else "com.example.app", "2", 2, 123)
        }
        try {
            val repo = ReleaseSourceRepository(ReleaseApi(client), inspector, preferences, packages)
            val app = repo.search(AppSource.GITHUB, "owner/app", 0).items.single()
            assertEquals("https://example.test/universal.apk", repo.downloadMeta(AppSource.GITHUB, app).url)
            repo.setAssetFilter(app, "SpEcIaL")
            assertEquals("https://example.test/special.apk", repo.downloadMeta(AppSource.GITHUB, app).url)
            assertEquals(app.packageName, repo.search(AppSource.GITHUB, "owner/app", 0).items.single().packageName)
            assertEquals(app.packageName, repo.appDetail(AppSource.GITHUB, app.appId, app.packageName).app.packageName)
            assertEquals(1, repo.checkUpdates(AppSource.GITHUB).size)
            val restored = ReleaseSourceRepository(ReleaseApi(client), inspector, preferences, packages)
            assertEquals("SpEcIaL", restored.assetFilter(app))
            assertEquals("https://example.test/special.apk", restored.downloadMeta(AppSource.GITHUB, app).url)
            repo.setAssetFilter(app, "other")
            assertFailsWith<ReleaseAssetFilterException> { repo.downloadMeta(AppSource.GITHUB, app) }
            val recovery = repo.search(AppSource.GITHUB, "owner/app", 0).items.single()
            assertEquals(app.packageName, recovery.packageName)
            assertFailsWith<ReleaseAssetFilterException> { repo.appDetail(AppSource.GITHUB, recovery.appId, recovery.packageName) }
            repo.setAssetFilter(app, "  ")
            assertEquals("https://example.test/universal.apk", repo.downloadMeta(AppSource.GITHUB, app).url)
        } finally { client.close() }
    }

    @Test
    fun gitlabRuleUsesFilenameAndSurvivesRestart() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/api/v4/projects/group%2Fapp" -> "{}"
                "/api/v4/projects/group%2Fapp/releases" -> """[{"assets":{"links":[
                    {"name":"download","url":"https://example.test/universal.apk"},
                    {"name":"download","url":"https://example.test/specific.apk"}
                ]}}]"""
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val prefs = ReleaseTestPreferences()
        val installed = InstalledPackagesRepository { emptyList() }
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long) = ReleaseApkIdentity("com.example.app", "1", 1, 123)
        }
        try {
            val repo = ReleaseSourceRepository(ReleaseApi(client), inspector, prefs, installed)
            val app = repo.search(AppSource.GITLAB, "group/app", 0).items.single()
            repo.setAssetFilter(app, "specific")
            val restored = ReleaseSourceRepository(ReleaseApi(client), inspector, prefs, installed)
            val searched = restored.search(AppSource.GITLAB, "group/app", 0).items.single()
            assertEquals("https://example.test/specific.apk", restored.downloadMeta(AppSource.GITLAB, searched).url)
            restored.setAssetFilter(app, "not-found-secret")
            val recovery = restored.search(AppSource.GITLAB, "group/app", 0).items.single()
            assertEquals(app.packageName, recovery.packageName)
            val error = assertFailsWith<ReleaseAssetFilterException> { restored.downloadMeta(AppSource.GITLAB, recovery) }
            assertTrue(!error.message.orEmpty().contains("not-found-secret"))
        } finally { client.close() }
    }

    @Test
    fun preferenceChangesApplyToSearchDetailsDownloadAndUpdates() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/repos/owner/app" -> "{}"
                "/repos/owner/app/releases" -> """[
                    {"prerelease":true,"body":"preview","assets":[{"name":"app.apk","browser_download_url":"https://example.test/preview.apk"}]},
                    {"body":"stable","assets":[{"name":"app.apk","browser_download_url":"https://example.test/stable.apk"}]}
                ]"""
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val preferences = ReleaseTestPreferences()
        val packages = InstalledPackagesRepository { listOf(InstalledPackage("com.example.app", versionCode = 1, isSystemApp = false, versionName = "1.0")) }
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity {
                val preview = url.contains("preview")
                return ReleaseApkIdentity("com.example.app", if (preview) "3.0-beta1" else "2.0", if (preview) 3 else 2, 123)
            }
        }
        try {
            val repository = ReleaseSourceRepository(ReleaseApi(client), inspector, preferences, packages)
            val stable = repository.search(AppSource.GITHUB, "owner/app", 0).items.single()
            assertEquals(2L, stable.versionCode)
            assertEquals(2L, repository.appDetail(AppSource.GITHUB, stable.appId, stable.packageName).app.versionCode)
            assertEquals("https://example.test/stable.apk", repository.downloadMeta(AppSource.GITHUB, stable).url)
            preferences.setPrereleases(true)
            val preview = repository.search(AppSource.GITHUB, "owner/app", 0).items.single()
            assertEquals(3L, preview.versionCode)
            assertEquals(3L, repository.appDetail(AppSource.GITHUB, stable.appId, stable.packageName).app.versionCode)
            assertFailsWith<MarketException> { repository.downloadMeta(AppSource.GITHUB, stable) }
            assertEquals("https://example.test/preview.apk", repository.downloadMeta(AppSource.GITHUB, preview).url)
            assertEquals(3L, repository.checkUpdates(AppSource.GITHUB).single().versionCode)
            assertEquals(3L, repository.checkManualUpdate(AppSource.GITHUB, ManualUpdateRequest(stable.packageName, 1)).app?.versionCode)
            preferences.setPrereleases(false)
            assertEquals(2L, repository.appDetail(AppSource.GITHUB, stable.appId, stable.packageName).app.versionCode)
            assertEquals(2L, repository.checkUpdates(AppSource.GITHUB).single().versionCode)
        } finally { client.close() }
    }

    @Test
    fun installedPreviewContinuesItsChannelWhenPreferenceIsOff() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/repos/owner/app" -> "{}"
                "/repos/owner/app/releases" -> """[
                    {"prerelease":true,"assets":[{"name":"app.apk","browser_download_url":"https://example.test/preview.apk"}]},
                    {"assets":[{"name":"app.apk","browser_download_url":"https://example.test/stable.apk"}]}
                ]"""
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val preferences = ReleaseTestPreferences()
        val packages = InstalledPackagesRepository { listOf(InstalledPackage("com.example.app", versionCode = 2, isSystemApp = false, versionName = "2.0-beta1")) }
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity =
                if (url.contains("preview")) ReleaseApkIdentity("com.example.app", "2.0-beta2", 3, 123)
                else ReleaseApkIdentity("com.example.app", "1.0", 1, 123)
        }
        try {
            val repository = ReleaseSourceRepository(ReleaseApi(client), inspector, preferences, packages)
            val stable = repository.search(AppSource.GITHUB, "owner/app", 0).items.single()
            repository.appDetail(AppSource.GITHUB, stable.appId, stable.packageName)
            val update = repository.checkUpdates(AppSource.GITHUB).single()
            assertEquals(3L, update.versionCode)
            assertEquals(3L, repository.checkManualUpdate(AppSource.GITHUB, ManualUpdateRequest(update.packageName, 2, "2.0-beta1")).app?.versionCode)
            assertEquals(3L, repository.appDetail(AppSource.GITHUB, update.appId, update.packageName).app.versionCode)
            assertEquals("https://example.test/preview.apk", repository.downloadMeta(AppSource.GITHUB, update).url)
        } finally { client.close() }
    }

    @Test
    fun searchDownloadAndRestartedUpdatesUseApkVersionAndPersistedRepository() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/search/repositories" -> """{"total_count":1,"items":[{"html_url":"https://github.com/owner/app"}]}"""
                "/repos/owner/app" -> """{"description":"Android app","owner":{"avatar_url":"https://example.test/icon.png"}}"""
                "/repos/owner/app/releases" -> """[{"tag_name":"v999.0","body":"Changes","assets":[{"name":"app.apk","browser_download_url":"https://example.test/app.apk","size":123,"digest":"sha256:${"a".repeat(64)}"}]}]"""
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val preferences = ReleaseTestPreferences()
        val packages = InstalledPackagesRepository { listOf(InstalledPackage("com.example.app", versionCode = 10, isSystemApp = false, versionName = "1.0")) }
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long) = ReleaseApkIdentity("com.example.app", "1.1", 11, 123)
        }
        try {
            val repository = ReleaseSourceRepository(ReleaseApi(client), inspector, preferences, packages)
            val search = repository.search(AppSource.GITHUB, "example", 0)
            val app = search.items.single()
            assertEquals(11L, app.versionCode)
            assertEquals("1.1", app.versionName)
            assertEquals("com.example.app", app.packageName)
            assertEquals(false, search.hasMore)
            assertTrue(repository.checkUpdates(AppSource.GITHUB).isEmpty(), "Search alone must not bind update repositories")
            assertEquals("a".repeat(64), repository.downloadMeta(AppSource.GITHUB, app).parts.single().hash)
            val restored = ReleaseSourceRepository(ReleaseApi(client), inspector, preferences, packages)
            assertEquals(11L, restored.appDetail(AppSource.GITHUB, app.appId, app.packageName).app.versionCode)
            assertEquals(app.packageName, restored.checkUpdates(AppSource.GITHUB).single().packageName)
            assertEquals(ManualUpdateStatus.UPDATE_AVAILABLE,
                restored.checkManualUpdate(AppSource.GITHUB, ManualUpdateRequest(app.packageName, 10)).status)
            assertEquals(ManualUpdateStatus.RECOGNIZED_NO_UPDATE,
                restored.checkManualUpdate(AppSource.GITHUB, ManualUpdateRequest(app.packageName, 11)).status)
            assertTrue(restored.checkUpdates(AppSource.GITLAB).isEmpty())
        } finally { client.close() }
    }
}

internal class ReleaseTestPreferences : PreferencesDataSource {
    private val strings = mutableMapOf<StringPreferenceKey, MutableStateFlow<String?>>()
    private val booleans = mutableMapOf<BooleanPreferenceKey, MutableStateFlow<Boolean>>()
    override fun observe(key: StringPreferenceKey): Flow<String?> = strings.getOrPut(key) { MutableStateFlow(null) }
    override fun observe(key: BooleanPreferenceKey): Flow<Boolean> = booleans.getOrPut(key) { MutableStateFlow(key.default) }
    fun setPrereleases(value: Boolean) { booleans.getOrPut(IncludePrereleaseUpdatesKey) { MutableStateFlow(false) }.value = value }
    override suspend fun update(namespace: String, changes: PreferenceChanges) {
        changes.strings.forEach { (key, value) -> strings.getOrPut(key) { MutableStateFlow(null) }.value = value }
    }
}
