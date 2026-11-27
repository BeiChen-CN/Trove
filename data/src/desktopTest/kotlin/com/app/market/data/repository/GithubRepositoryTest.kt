package com.app.market.data.repository

import com.app.market.data.local.StringPreferenceKey
import com.app.market.data.local.cache.NoPageContentStore
import com.app.market.data.local.cache.PageContentStore
import com.app.market.data.local.cache.TestPageContentStore
import com.app.market.data.remote.releases.GithubReleaseMirror
import com.app.market.data.remote.releases.GithubTokenHolder
import com.app.market.data.remote.releases.ReleaseApi
import com.app.market.data.remote.releases.ReleaseApkIdentity
import com.app.market.data.remote.releases.ReleaseApkInspector
import com.app.market.domain.exception.MarketException
import com.app.market.domain.exception.ReleaseAssetFilterException
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.repository.InstalledPackagesRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GithubRepositoryTest {
    @Test
    fun readmeDecodesUtf8AndUsesGithubLogin() = runBlocking {
        val markdown = "# 应用\n\n仓库介绍"
        val encoded = Base64.encode(markdown.encodeToByteArray()).chunked(8).joinToString("\\n")
        val htmlUrl = "https://github.com/owner/app/blob/main/docs/README.md"
        val client = HttpClient(MockEngine { request ->
            assertEquals("api.github.com", request.url.host)
            assertEquals("Bearer fixture", request.headers[HttpHeaders.Authorization])
            when (request.url.encodedPath) {
                "/repos/owner/app/readme" -> respond(
                    """{"encoding":"base64","content":"$encoded","html_url":"$htmlUrl"}""",
                )
                "/repos/owner/missing/readme" -> respond("{}", HttpStatusCode.NotFound)
                else -> error("Unexpected request ${request.url}")
            }
        })
        try {
            val repository = repository(client)
            val readme = requireNotNull(repository.readme(app))
            assertEquals(markdown, readme.markdown)
            assertEquals(htmlUrl, readme.htmlUrl)
            assertNull(repository.readme(app.copy(openLink = "https://github.com/owner/missing")))
        } finally { client.close() }
    }

    @Test
    fun readmeUsesTheSameApiForRawContent() = runBlocking {
        val path = "/repos/owner/app/readme"
        val client = HttpClient(MockEngine { request ->
            assertEquals(path, request.url.encodedPath)
            assertEquals("Bearer fixture", request.headers[HttpHeaders.Authorization])
            when (request.headers[HttpHeaders.Accept]) {
                "application/vnd.github+json" -> respond("""{"encoding":"none"}""")
                "application/vnd.github.raw+json" -> respond("# Large README")
                else -> error("Unexpected media type")
            }
        })
        try {
            assertEquals("# Large README", repository(client).readme(app)?.markdown)
        } finally { client.close() }
    }

    @Test
    fun pagesKeepPrereleasesAndTextOnlyEntriesAndAdvancePastDrafts() = runBlocking {
        val pages = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            assertEquals("/repos/owner/app/releases", request.url.encodedPath)
            assertEquals("20", request.url.parameters["per_page"])
            assertEquals("Bearer fixture", request.headers[HttpHeaders.Authorization])
            val page = requireNotNull(request.url.parameters["page"])
            pages += page
            when (page) {
                "1" -> respond(
                    """[{"id":6,"tag_name":"v4-draft","draft":true}]""",
                    headers = headersOf(HttpHeaders.Link, "<https://api.github.com/repos/owner/app/releases?page=2>; rel=\"next\""),
                )
                "2" -> respond(
                    """[
                    {"id":5,"tag_name":"v3-beta","prerelease":true,"name":"Preview","body":"Notes","published_at":"2026-01-01T00:00:00Z","assets":[${asset("app.apk", "v3-beta")}]},
                    {"id":4,"tag_name":"v2","assets":[${asset("app.apk", "v2", repo = "other/app")}]},
                    {"id":3,"tag_name":"release/v1","assets":[${asset("app.apk", "release/v1", urlTag = "release%2Fv1")}]}
                    ]""",
                    headers = headersOf(HttpHeaders.Link, "<https://api.github.com/repos/owner/app/releases?page=1>; rel=\"prev\""),
                )
                else -> error("Unexpected page $page")
            }
        })
        try {
            val repository = repository(client)
            val first = repository.releases(app)
            assertTrue(first.releases.isEmpty())
            assertEquals(1, first.nextPage)
            val second = repository.releases(app, requireNotNull(first.nextPage))
            assertEquals(listOf(5L, 4L, 3L), second.releases.map { it.id })
            assertEquals(listOf(true, false, true), second.releases.map { it.hasApk })
            val preview = second.releases.first()
            assertTrue(preview.prerelease)
            assertEquals("Preview", preview.name)
            assertEquals("Notes", preview.notes)
            assertEquals("2026-01-01T00:00:00Z", preview.publishedAt)
            assertNull(second.nextPage)
            assertEquals(listOf("1", "2"), pages)
        } finally { client.close() }
    }

    @Test
    fun downloadSelectsHistoricalReleaseThroughMirrorAndUsesRealApkIdentity() = runBlocking {
        val candidateNames = listOf("universal-wrong-package.apk", "universal-wrong-version.apk", "universal-wrong-abi.apk", "universal-split.apk", "universal-valid.apk")
        val body = releaseBody(candidateNames.map { asset(it, "v1") } + asset("universal-wrong-tag.apk", "v2"))
        val paths = mutableListOf<String>()
        val inspected = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            assertEquals("Bearer fixture", request.headers[HttpHeaders.Authorization])
            paths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/repos/owner/app/releases" -> respond("[$body]")
                "/repos/owner/app/releases/7" -> respond(body)
                else -> error("Unexpected request ${request.url}")
            }
        })
        val prefs = ReleaseTestPreferences()
        val mirror = "https://mirror.example"
        prefs.put(StringPreferenceKey("features", "github_release_mirror"), mirror)
        val repository = repository(client, prefs) { url, _ ->
            assertTrue(url.startsWith("$mirror/https://github.com/owner/app/releases/download/v1/"))
            val name = url.substringAfterLast('/')
            inspected += name
            when (name) {
                "universal-wrong-package.apk" -> identity.copy(packageName = "com.example.other")
                "universal-wrong-version.apk" -> identity.copy(versionName = "2")
                "universal-wrong-abi.apk" -> identity.copy(nativeAbis = setOf("x86_64"))
                "universal-split.apk" -> identity.copy(isSplit = true)
                "universal-valid.apk" -> identity
                else -> error("Unexpected APK $name")
            }
        }
        try {
            val release = repository.releases(app).releases.single()
            assertTrue(release.hasApk)
            val meta = repository.downloadMeta(app, release.copy(notes = "stale"))
            assertEquals(candidateNames, inspected)
            assertEquals(listOf("/repos/owner/app/releases", "/repos/owner/app/releases/7"), paths)
            assertEquals("$mirror/https://github.com/owner/app/releases/download/v1/universal-valid.apk", meta.url)
            assertEquals(meta.url, meta.parts.single().url)
            assertEquals(hash, meta.parts.single().hash)
            assertEquals("1", meta.versionName)
            assertEquals(10L, meta.versionCode)
            assertEquals("Historical notes", meta.changeLog)
            assertEquals(listOf("arm64-v8a"), meta.abis)
            assertNull(prefs.read(StringPreferenceKey("release_sources", "github.${app.packageName}")))
            inspected.clear()
            assertFailsWith<MarketException> { repository.downloadMeta(app, release, "universal-wrong-abi.apk") }
            assertEquals(listOf("universal-wrong-abi.apk"), inspected)
            inspected.clear()
            assertEquals(meta.url, repository.downloadMeta(app, release, "universal-valid.apk").url)
            assertEquals(listOf("universal-valid.apk"), inspected)
        } finally { client.close() }
    }

    @Test
    fun rejectsTagChangesUnavailableAssetsAndUnverifiableApks() = runBlocking {
        val names = listOf("valid.apk", "misleading.apk")
        val body = releaseBody(names.map { asset(it, "v1") })
        val client = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/repos/owner/app/releases" -> respond("[$body]")
                "/repos/owner/app/releases/7" -> respond(body)
                "/repos/owner/app/releases/8" -> respond(body)
                else -> error("Unexpected request ${request.url}")
            }
        })
        var inspected = 0
        val repository = repository(client) { _, _ ->
            inspected++
            identity.copy(nativeAbis = null)
        }
        try {
            val release = repository.releases(app).releases.single()
            assertFailsWith<MarketException> { repository.downloadMeta(app, release.copy(tagName = "v2")) }
            assertFailsWith<MarketException> { repository.downloadMeta(app, release.copy(id = 8)) }
            repository.setAssetFilter(app, "not-present")
            assertFalse(repository.releases(app).releases.single().hasApk)
            assertFailsWith<ReleaseAssetFilterException> { repository.downloadMeta(app, release) }
            assertEquals(0, inspected)
            repository.setAssetFilter(app, "VALID")
            assertFailsWith<MarketException> { repository.downloadMeta(app, release) }
            assertEquals(1, inspected)
        } finally { client.close() }
    }

    @Test
    fun readmePinsTokenAcrossRawRequestsAndCachesOnlyAnonymousContent() = runBlocking {
        val tokens = GithubTokenHolder()
        val store = TestPageContentStore()
        val headers = mutableListOf<String?>()
        val client = HttpClient(MockEngine { request ->
            val auth = request.headers[HttpHeaders.Authorization]
            headers += auth
            when (request.headers[HttpHeaders.Accept]) {
                "application/vnd.github+json" -> {
                    tokens.token = if (auth == null) "signed-in-during-request" else ""
                    respond("""{"encoding":"none"}""")
                }
                "application/vnd.github.raw+json" -> respond(if (auth == null) "# Public" else "# Private")
                else -> error("Unexpected media type")
            }
        })
        try {
            val repository = repository(client, tokens = tokens, store = store)
            assertNull(repository.cachedReadme(app))
            assertEquals("# Public", repository.readme(app)?.markdown)
            assertEquals("# Private", repository.readme(app)?.markdown)
            val reopened = repository(client, tokens = tokens, store = store)
            assertEquals("# Public", reopened.cachedReadme(app.copy(openLink = "https://github.com/OWNER/APP"))?.markdown)
            assertNull(reopened.cachedReadme(app.copy(openLink = "https://github.com/OWNER/OTHER")))
            assertEquals(listOf(null, null, "Bearer signed-in-during-request", "Bearer signed-in-during-request"), headers)
            assertFalse(store.entries.values.single().contains("Private"))
        } finally { client.close() }
    }

    @Test
    fun releasePagesCacheOnlyAnonymousDisplayDataWithPerPageAndFilterKeys() = runBlocking {
        val tokens = GithubTokenHolder()
        val store = TestPageContentStore()
        val prefs = ReleaseTestPreferences()
        var requests = 0
        val assets = listOf(asset("universal-fixture.apk", "v1"))
        val client = HttpClient(MockEngine { request ->
            requests++
            val first = request.url.parameters["page"] == "1"
            if (request.headers[HttpHeaders.Authorization] != null) {
                tokens.token = ""
                respond("""[{"id":80,"tag_name":"private-tag","body":"private notes"}]""")
            } else if (first) {
                respond("[${releaseBody(assets)}]", headers = headersOf(
                    HttpHeaders.Link, "<https://api.github.com/repos/owner/app/releases?page=2>; rel=\"next\"",
                ))
            } else {
                respond("[]")
            }
        })
        try {
            val repository = repository(client, prefs, tokens, store)
            val first = repository.releases(app)
            assertEquals(1, first.nextPage)
            assertTrue(first.releases.single().hasApk)
            assertNull(repository.cachedReleases(app, 1))
            assertEquals(emptyList(), repository.releases(app, 1).releases)
            val reopened = repository(client, prefs, tokens, store)
            assertEquals(first, reopened.cachedReleases(app))
            assertEquals(emptyList(), reopened.cachedReleases(app, 1)?.releases)
            assertNull(reopened.cachedReleases(app.copy(packageName = "com.example.other")))
            assertEquals(2, requests)

            tokens.token = "fixture"
            assertEquals("private notes", reopened.releases(app).releases.single().notes)
            assertEquals(first, reopened.cachedReleases(app))
            assertEquals(2, store.entries.size)
            assertEquals(listOf("universal-fixture.apk"), reopened.cachedReleases(app)?.releases?.single()?.apkAssets?.map { it.name })
            assertTrue(store.entries.values.none { it.contains("/releases/download/") || it.contains(hash) || it.contains("private notes") })

            reopened.setAssetFilter(app, "not-present")
            assertNull(reopened.cachedReleases(app))
            assertFalse(reopened.releases(app).releases.single().hasApk)
            assertFalse(requireNotNull(reopened.cachedReleases(app)).releases.single().hasApk)
        } finally { client.close() }
    }

    @Test
    fun cachesPublicAppDetailAcrossRepositoryInstancesWithoutCachingAuthenticatedResponses() = runBlocking {
        val tokens = GithubTokenHolder()
        val store = TestPageContentStore()
        val prefs = ReleaseTestPreferences()
        var requests = 0
        val client = HttpClient(MockEngine { request ->
            requests++
            val description = if (request.headers[HttpHeaders.Authorization] == null) "Public details" else "Private details"
            when (request.url.encodedPath) {
                "/repos/owner/app" -> respond("""{"description":"$description","private":false}""")
                "/repos/owner/app/releases" -> respond("[${releaseBody(listOf(asset("app.apk", "v1")))}]")
                else -> error("Unexpected request ${request.url}")
            }
        })
        try {
            val publicRepository = repository(client, prefs, tokens, store) { _, _ -> identity }
            val found = publicRepository.search(AppSource.GITHUB, app.openLink, 0).items.single()
            assertEquals("Public details", publicRepository.appDetail(found.source, found.appId, found.packageName).introduction)
            assertEquals(4, requests)

            val reopened = repository(client, prefs, tokens, store) { _, _ -> identity }
            val cached = requireNotNull(reopened.cachedGithubDetail(found.appId, found.packageName))
            assertEquals("Public details", cached.introduction)
            assertEquals(app.openLink, cached.app.openLink)
            assertEquals(0L, cached.app.apkSize)
            assertEquals(4, requests)

            tokens.token = "fixture"
            assertEquals("Private details", reopened.appDetail(found.source, found.appId, found.packageName).introduction)
            assertEquals("Public details", reopened.cachedGithubDetail(found.appId, found.packageName)?.introduction)
            assertFalse(store.entries.values.single().contains("Private details"))
        } finally { client.close() }
    }

    @Test
    fun rankingChecksLatestStableAssetAndCachesOnlySuccessfulResponses() = runBlocking {
        val requests = mutableListOf<String>()
        HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            requests += path
            when (path) {
                "/repos/owner/app/releases/latest" -> respond(releaseBody(listOf(asset("app-arm64.apk", "v1"))))
                "/repos/owner/empty/releases/latest" -> respond("{}", HttpStatusCode.NotFound)
                "/repos/owner/limited/releases/latest" -> respond("{}", HttpStatusCode.TooManyRequests)
                else -> error("Unexpected request $path")
            }
        }).use { http ->
            val repository = repository(http)
            val available = com.app.market.domain.model.market.GithubApkAvailability.AVAILABLE
            val unavailable = com.app.market.domain.model.market.GithubApkAvailability.UNAVAILABLE
            repeat(2) { assertEquals(available, repository.githubApkStatus(app.openLink).availability) }
            assertEquals(unavailable, repository.githubApkStatus("https://github.com/owner/empty").availability)
            val limited = repository.githubApkStatus("https://github.com/owner/limited")
            assertEquals(com.app.market.domain.model.market.GithubApkAvailability.UNKNOWN, limited.availability)
            assertTrue(limited.rateLimited)
            assertTrue(repository.githubApkStatus("https://github.com/owner/limited").rateLimited)
            assertEquals(1, requests.count { it == "/repos/owner/app/releases/latest" })
            assertEquals(1, requests.count { it == "/repos/owner/limited/releases/latest" })
        }
    }

    @Test
    fun perAppChannelAndExcludeRuleOverrideTheGlobalUpdatePolicy() = runBlocking {
        val stable = """{"id":7,"tag_name":"v2","assets":[${asset("app-release.apk", "v2")}]}"""
        val preview = """{"id":8,"tag_name":"v3-beta","prerelease":true,"assets":[${asset("app-preview.apk", "v3-beta")}]}"""
        val client = HttpClient(MockEngine { request -> when (request.url.encodedPath) {
            "/repos/owner/app" -> respond("""{"description":"Example","owner":{"avatar_url":"https://avatars.githubusercontent.com/u/1"}}""")
            "/repos/owner/app/releases" -> respond("[$preview, $stable]")
            else -> error("Unexpected request ${request.url}")
        } })
        val prefs = ReleaseTestPreferences()
        val repository = repository(client, prefs) { url, _ ->
            if (url.endsWith("app-preview.apk")) identity.copy(versionName = "3-beta", versionCode = 30) else identity
        }
        val prerelease = com.app.market.domain.repository.ReleaseChannel.PRERELEASE
        val stableOnly = com.app.market.domain.repository.ReleaseChannel.STABLE
        fun rules(channel: com.app.market.domain.repository.ReleaseChannel, exclude: String = "") =
            com.app.market.domain.repository.ReleaseRules(channel = channel, exclude = exclude)
        try {
            suspend fun latestVersion(): String =
                repository.search(AppSource.GITHUB, app.openLink, 0).items.single().versionName

            assertEquals("1", latestVersion())
            val found = repository.search(AppSource.GITHUB, app.openLink, 0).items.single()

            repository.setReleaseRules(found, rules(prerelease))
            assertEquals("3-beta", latestVersion())

            // 全局开启测试版时，单个应用仍可固定只跟正式版。
            prefs.setPrereleases(true)
            repository.setReleaseRules(found, rules(stableOnly))
            assertEquals("1", latestVersion())

            // 排除规则只作用于文件名：发布列表仍列出全部变体，自动选择会跳过被排除的包。
            repository.setReleaseRules(found, rules(stableOnly, exclude = "preview"))
            assertEquals(listOf(false, true), repository.releases(found).releases.map { it.hasApk })
            assertEquals(listOf("app-preview.apk", "app-release.apk"), repository.releases(found).releases.flatMap { it.apkAssets }.map { it.name })
            assertEquals(rules(stableOnly, exclude = "preview"), repository.releaseRules(found))
            repository.setReleaseRules(found, rules(prerelease, exclude = "preview"))
            // 最新发布的包被全部排除时，检索只返回不带版本的规则占位条目。
            val recovery = repository.search(AppSource.GITHUB, app.openLink, 0).items.single()
            assertEquals(0L, recovery.versionCode)
            assertEquals(app.packageName, recovery.packageName)
            assertEquals("1", repository.setReleaseRules(found, rules(stableOnly, exclude = "preview")).let { latestVersion() })
        } finally { client.close() }
    }

    private fun repository(
        client: HttpClient,
        prefs: ReleaseTestPreferences = ReleaseTestPreferences(),
        tokens: GithubTokenHolder = GithubTokenHolder().apply { token = "fixture" },
        store: PageContentStore = NoPageContentStore,
        inspect: suspend (String, Long) -> ReleaseApkIdentity = { _, _ -> error("Unexpected inspection") },
    ): ReleaseSourceRepository {
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity = inspect.invoke(url, size)
        }
        return ReleaseSourceRepository(
            ReleaseApi(client, tokens), inspector, prefs, InstalledPackagesRepository { emptyList() },
            cpuArchitecture = "arm64-v8a", mirror = GithubReleaseMirror(prefs), pageContentStore = store,
        )
    }

    private fun releaseBody(assets: List<String>): String =
        """{"id":7,"tag_name":"v1","body":"Historical notes","assets":[${assets.joinToString()}]}"""

    private fun asset(name: String, tag: String, repo: String = "owner/app", urlTag: String = tag): String =
        """{"name":"$name","browser_download_url":"https://github.com/$repo/releases/download/$urlTag/$name","size":123,"digest":"sha256:$hash"}"""

    private val hash = "a".repeat(64)
    private val app = MarketAppInfo(
        appId = 42, packageName = "com.example.app", displayName = "App", publisherName = "Owner", versionName = "3",
        versionCode = 30, icon = "", apkSize = 123, ratingScore = 0.0, openLink = "https://github.com/owner/app", source = AppSource.GITHUB,
    )
    private val identity = ReleaseApkIdentity(app.packageName, "1", 10, 123, nativeAbis = setOf("arm64-v8a"))
}
