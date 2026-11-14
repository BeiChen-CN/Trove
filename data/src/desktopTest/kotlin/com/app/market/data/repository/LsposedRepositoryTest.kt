package com.app.market.data.repository

import com.app.market.data.remote.lsposed.LsposedApi
import com.app.market.data.remote.releases.ReleaseApkIdentity
import com.app.market.data.remote.releases.ReleaseApkInspector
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LsposedRepositoryTest {
    @Test
    fun searchResolvesReleaseAndChecksUpdateByApkVersionCode() = runBlocking {
        var inspected = 0
        var inspectedUrl = ""
        val preferences = ReleaseTestPreferences()
        val mirrorKey = com.app.market.data.local.StringPreferenceKey("features", "github_release_mirror")
        preferences.put(mirrorKey, "https://mirror.example")
        val client = HttpClient(MockEngine { request ->
            val body = when (request.url.encodedPath) {
                "/search.json" -> """[{"name":"org.matrix.chromext","description":"ChromeXt","summary":"Chromium userscript support","authors":"JingMatrix"}]"""
                "/module/org.matrix.chromext.json" -> """{
                    "name":"org.matrix.chromext","description":"ChromeXt","summary":"Chromium userscript support",
                    "homepageUrl":"https://github.com/JingMatrix/ChromeXt",
                    "collaborators":[{"login":"JingMatrix","name":"JingMatrix"}],
                    "latestRelease":"18-3.9.1","latestReleaseTime":"2026-10-21T01:37:25Z",
                    "readmeHTML":"<p>Readme</p><img src=\"https://example.test/shot.png\">",
                    "releases":[{"tagName":"18-3.9.1","descriptionHTML":"<p>Fixes</p>",
                        "releaseAssets":[{"name":"ChromeXt.apk","contentType":"application/vnd.android.package-archive",
                        "originalDownloadUrl":"https://github.com/Xposed-Modules-Repo/org.matrix.chromext/releases/download/18-3.9.1/ChromeXt.apk",
                        "size":129383}]}]
                }"""
                else -> error("Unexpected request ${request.url}")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity {
                inspected++
                inspectedUrl = url
                return ReleaseApkIdentity("org.matrix.chromext", "3.9.1", 18, size)
            }
        }
        val packages = InstalledPackagesRepository {
            listOf(InstalledPackage("org.matrix.chromext", versionCode = 17, isSystemApp = false, versionName = "3.9.0"))
        }
        try {
            val repository = LsposedRepository(LsposedApi(client), inspector, packages,
                mirror = com.app.market.data.remote.releases.GithubReleaseMirror(preferences))
            val search = repository.search("chromext", 0)
            assertEquals(AppSource.LSPOSED, search.items.single().source)
            assertEquals("org.matrix.chromext", search.items.single().packageName)
            assertEquals(0, inspected, "Search must not download APK metadata")

            val detail = repository.appDetail("org.matrix.chromext")
            assertEquals(18L, detail.app.versionCode)
            assertEquals("3.9.1", detail.app.versionName)
            assertEquals("Fixes", detail.changeLog)
            assertEquals("https://example.test/shot.png", detail.screenshots.single().url)
            assertEquals(1, inspected)

            val meta = repository.downloadMeta(detail.app)
            assertEquals(AppSource.LSPOSED, meta.source)
            val asset = "https://github.com/Xposed-Modules-Repo/org.matrix.chromext/releases/download/18-3.9.1/ChromeXt.apk"
            assertEquals("https://mirror.example/$asset", inspectedUrl)
            assertEquals(inspectedUrl, meta.url)
            assertEquals(meta.url, meta.parts.single().url)
            preferences.put(mirrorKey, "")
            assertEquals(asset, repository.downloadMeta(detail.app).url)

            val update = repository.checkUpdates().single()
            assertEquals("org.matrix.chromext", update.packageName)
            assertEquals(17L, update.installedVersionCode)
            assertEquals(ManualUpdateStatus.UPDATE_AVAILABLE,
                repository.checkManualUpdate(ManualUpdateRequest("org.matrix.chromext", 17)).status)
            assertEquals(ManualUpdateStatus.RECOGNIZED_NO_UPDATE,
                repository.checkManualUpdate(ManualUpdateRequest("org.matrix.chromext", 18)).status)
            assertTrue(repository.search("missing", 0).items.isEmpty())
        } finally {
            client.close()
        }
    }

    @Test
    fun slowModuleDoesNotBlockNextAndResultsKeepInputOrder() = runBlocking {
        val started = Channel<Int>(Channel.UNLIMITED)
        val gates = List(6) { CompletableDeferred<Unit>() }
        val active = AtomicInteger()
        val maximum = AtomicInteger()
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity {
                val index = url.substringAfterLast("m").substringBefore('.').toInt()
                val count = active.incrementAndGet()
                maximum.updateAndGet { previous -> maxOf(previous, count) }
                try {
                    started.send(index)
                    gates[index].await()
                    return ReleaseApkIdentity("org.test.m$index", "manifest", 10, size)
                } finally {
                    active.decrementAndGet()
                }
            }
        }
        val (client, repository) = updateFixture(6, inspector)
        try {
            withTimeout(5_000) {
                val updates = async { repository.checkUpdates() }
                assertEquals(setOf(0, 1, 2, 3), (0..3).map { started.receive() }.toSet())
                gates[1].complete(Unit)
                assertEquals(4, started.receive())
                gates[4].complete(Unit)
                assertEquals(5, started.receive())
                assertTrue(!gates[0].isCompleted, "The first module must still be slow")
                gates.forEach { it.complete(Unit) }
                assertEquals((0..5).map { "org.test.m$it" }, updates.await().map { it.packageName })
                assertEquals(4, maximum.get())
            }
        } finally {
            client.close()
        }
    }

    @Test
    fun cancellingUpdateCancelsActiveAndWaitingModules() = runBlocking {
        val started = Channel<Unit>(Channel.UNLIMITED)
        val active = AtomicInteger()
        val calls = AtomicInteger()
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity {
                calls.incrementAndGet()
                active.incrementAndGet()
                try {
                    started.send(Unit)
                    awaitCancellation()
                } finally {
                    active.decrementAndGet()
                }
            }
        }
        val (client, repository) = updateFixture(6, inspector)
        try {
            withTimeout(5_000) {
                val updates = async { repository.checkUpdates() }
                repeat(4) { started.receive() }
                updates.cancelAndJoin()
                assertTrue(updates.isCancelled)
                assertEquals(0, active.get())
                assertEquals(4, calls.get())
            }
        } finally {
            client.close()
        }
    }

    @Test
    fun inspectionCancellationPropagates() = runBlocking {
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity {
                throw CancellationException("inspection cancelled")
            }
        }
        val (client, repository) = updateFixture(1, inspector)
        try {
            val error = try {
                repository.checkUpdates()
                null
            } catch (exception: CancellationException) {
                exception
            }
            assertEquals("inspection cancelled", error?.message)
        } finally {
            client.close()
        }
    }

    @Test
    fun individualFailuresAndManifestMismatchDoNotHideOtherUpdates() = runBlocking {
        val inspector = object : ReleaseApkInspector {
            override suspend fun inspect(url: String, size: Long): ReleaseApkIdentity = when {
                url.endsWith("m0.apk") -> throw IllegalStateException("inspection failed")
                url.endsWith("m1.apk") -> ReleaseApkIdentity("org.test.other", "wrong", 999, size)
                else -> ReleaseApkIdentity("org.test.m2", "manifest", 10, size)
            }
        }
        val (client, repository) = updateFixture(3, inspector)
        try {
            val updates = repository.checkUpdates()
            assertEquals(listOf("org.test.m2"), updates.map { it.packageName })
            assertEquals(10L, updates.single().versionCode)
        } finally {
            client.close()
        }
    }

    private fun updateFixture(count: Int, inspector: ReleaseApkInspector): Pair<HttpClient, LsposedRepository> {
        val client = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            val body = if (path == "/search.json") {
                (0 until count).joinToString(prefix = "[", postfix = "]") { """{"name":"org.test.m$it"}""" }
            } else {
                val name = path.substringAfterLast('/').removeSuffix(".json")
                """{"name":"$name","releases":[{"tagName":"999-guessed","releaseAssets":[{"name":"$name.apk","originalDownloadUrl":"https://github.com/test/$name.apk","size":1}]}]}"""
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        val installed = InstalledPackagesRepository {
            (0 until count).map { InstalledPackage("org.test.m$it", versionCode = 1, isSystemApp = false, versionName = "old") }
        }
        return client to LsposedRepository(LsposedApi(client), inspector, installed)
    }

    @Test
    fun htmlConversionKeepsReadableText() {
        assertEquals("Hello\nworld & more", htmlToText("<p>Hello</p><p>world &amp; more</p>"))
    }
}
