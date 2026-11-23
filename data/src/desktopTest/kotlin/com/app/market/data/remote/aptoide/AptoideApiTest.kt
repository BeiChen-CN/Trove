package com.app.market.data.remote.aptoide

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.ScreenshotOrientation
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AptoideApiTest {
    @Test
    fun searchUsesEncodedQueryAndProviderPagination() = runBlocking {
        val valid = appJson()
        val invalid = appJson(packageName = "invalid/package")
        withApi(MockEngine { request ->
            assertEquals(URLProtocol.HTTPS, request.url.protocol)
            assertEquals("ws75.aptoide.com", request.url.host)
            assertEquals("/api/7/apps/search", request.url.encodedPath)
            assertEquals("地图 & GPS/+", request.url.parameters["query"])
            assertEquals("20", request.url.parameters["limit"])
            assertEquals("20", request.url.parameters["offset"])
            respond(searchJson("$valid,$invalid,$valid", next = 40))
        }) { api ->
            val page = api.search("  地图 & GPS/+  ", 1)
            val app = page.items.single()
            assertEquals(AppSource.APTOIDE, app.source)
            assertEquals(PACKAGE_NAME, app.packageName)
            assertEquals(42L, app.appId)
            assertEquals(8L, app.versionCode)
            assertEquals(1234L, app.apkSize)
            assertEquals("Open Publisher", app.publisherName)
            assertEquals(4.3, app.ratingScore)
            assertEquals(1000L, app.downloadCount)
            assertTrue(page.hasMore)
        }
    }

    @Test
    fun searchStopsAtTheProviderLimitAndSkipsInvalidPages() = runBlocking {
        withApi(MockEngine { request ->
            assertEquals("980", request.url.parameters["offset"])
            respond(searchJson(appJson(), next = 1000))
        }) { api ->
            assertFalse(api.search("map", 49).hasMore)
        }
        withApi(MockEngine { error("Expected a local result") }) { api ->
            assertTrue(api.search("  ", 0).items.isEmpty())
            assertFalse(api.search("map", -1).hasMore)
            assertFalse(api.search("map", Int.MAX_VALUE).hasMore)
            assertFailsWith<MarketException> { api.search("a".repeat(257), 0) }
            assertFailsWith<MarketException> { api.detail("../meta") }
        }
    }

    @Test
    fun detailLoadsTheMetadataNodeAndFiltersArtwork() = runBlocking {
        withApi(MockEngine { request ->
            assertEquals("/api/7/app/get", request.url.encodedPath)
            assertEquals(PACKAGE_NAME, request.url.parameters["package_name"])
            assertEquals("meta", request.url.parameters["nodes"])
            assertEquals(null, request.url.parameters["app_id"])
            respond(detailJson(appJson()))
        }) { api ->
            val detail = api.detail(PACKAGE_NAME)
            assertEquals(AppSource.APTOIDE, detail.app.source)
            assertEquals("Open Maps summary", detail.brief)
            assertEquals("Open Maps description", detail.introduction)
            assertEquals("Fixes", detail.changeLog)
            assertEquals("Everyone", detail.ageClassification)
            assertEquals("https://example.org/privacy", detail.privacyUrl)
            assertEquals("https://open-maps.en.aptoide.com/", detail.app.openLink)
            assertEquals("https://pool.img.aptoide.com/store/shot.png", detail.screenshots.single().url)
            assertEquals(ScreenshotOrientation.LANDSCAPE, detail.screenshots.single().orientation)
        }
    }

    @Test
    fun downloadPinsAppIdAndCarriesTheVerifiedArtifactMetadata() = runBlocking {
        withApi(MockEngine { request ->
            assertEquals("/api/7/app/get", request.url.encodedPath)
            assertEquals("42", request.url.parameters["app_id"])
            assertEquals(null, request.url.parameters["package_name"])
            assertEquals("meta", request.url.parameters["nodes"])
            respond(detailJson(appJson(path = "http://pool.apk.aptoide.com/store/map.apk", alternate = APK_URL)))
        }) { api ->
            val meta = api.downloadMeta(selectedApp())
            assertEquals(AppSource.APTOIDE, meta.source)
            assertEquals(PACKAGE_NAME, meta.packageName)
            assertEquals(8L, meta.versionCode)
            assertEquals(APK_URL, meta.url)
            assertEquals(1234L, meta.size)
            val part = meta.parts.single()
            assertEquals("base.apk", part.name)
            assertEquals("base", part.type)
            assertEquals(meta.url, part.url)
            assertEquals(meta.size, part.size)
            assertEquals("0123456789abcdef0123456789abcdef", part.hash)
        }
    }

    @Test
    fun downloadRejectsIdentityAndIntegrityMismatches() = runBlocking {
        val variants = listOf(
            appJson(packageName = "app.other.maps"),
            appJson(id = 43),
            appJson(versionCode = 9),
            appJson(versionName = "2.0"),
            appJson(checksum = "not-a-checksum"),
            appJson(fileSize = 0),
            appJson(fileSize = Long.MAX_VALUE),
            appJson(size = 1235),
            appJson(path = "http://pool.apk.aptoide.com/store/map.apk"),
            appJson(path = "https://pool.apk.aptoide.com.evil.test/store/map.apk"),
            appJson(path = "https://pool.apk.aptoide.com@evil.test/store/map.apk"),
            appJson(path = "https://pool.apk.aptoide.com:8443/store/map.apk"),
            appJson(path = "https://pool.apk.aptoide.com/store/../map.apk"),
            appJson(path = "https://pool.apk.aptoide.com/store/map.xapk"),
        )
        for (data in variants) {
            withApi(MockEngine { respond(detailJson(data)) }) { api ->
                assertFailsWith<MarketException>(data) { api.downloadMeta(selectedApp()) }
            }
        }
    }

    @Test
    fun bundleMetadataKeepsDetailsVisibleButBlocksDownloads() = runBlocking {
        val variants = listOf(
            appJson(bundleFields = "\"aab\":null,\"obb\":{\"main\":{}}"),
            appJson(bundleFields = "\"aab\":{\"splits\":[{}]},\"obb\":null"),
            appJson(fileFields = ",\"splits\":[{}]"),
        )
        for (data in variants) {
            withApi(MockEngine { respond(detailJson(data)) }) { api ->
                assertTrue(api.detail(PACKAGE_NAME).app.downloadBlockReason.isNotBlank())
                assertFailsWith<MarketException> { api.downloadMeta(selectedApp()) }
            }
        }
    }

    @Test
    fun metadataRejectsRedirectsAndOversizedBodies() = runBlocking {
        withApi(MockEngine { request ->
            assertEquals("ws75.aptoide.com", request.url.host)
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.org/other"))
        }) { api ->
            assertFailsWith<MarketException> { api.detail(PACKAGE_NAME) }
        }
        withApi(MockEngine { respond(" ".repeat(1024 * 1024 + 1)) }) { api ->
            assertFailsWith<MarketException> { api.detail(PACKAGE_NAME) }
        }
        withApi(MockEngine { respond("""{"info":{"status":"FAIL"}}""") }) { api ->
            assertFailsWith<MarketException> { api.detail(PACKAGE_NAME) }
        }
    }

    @Test
    fun metadataPropagatesCancellation() = runBlocking {
        withApi(MockEngine { throw CancellationException("cancel request") }) { api ->
            assertFailsWith<CancellationException> { api.detail(PACKAGE_NAME) }
        }
    }

    private suspend fun withApi(engine: MockEngine, block: suspend (AptoideApi) -> Unit) {
        val client = HttpClient(engine)
        try {
            block(AptoideApi(client))
        } finally {
            client.close()
            engine.close()
        }
    }

    private fun selectedApp() = MarketAppInfo(
        appId = 42,
        packageName = PACKAGE_NAME,
        displayName = "Open Maps",
        publisherName = "Open Publisher",
        versionName = "1.0",
        versionCode = 8,
        icon = "",
        apkSize = 1234,
        ratingScore = 0.0,
        source = AppSource.APTOIDE,
    )

    private fun searchJson(rows: String, next: Int) =
        """{"info":{"status":"OK"},"datalist":{"total":1000,"next":$next,"list":[$rows]}}"""

    private fun detailJson(data: String) =
        """{"info":{"status":"OK"},"nodes":{"meta":{"info":{"status":"OK"},"data":$data}}}"""

    private fun appJson(
        packageName: String = PACKAGE_NAME,
        id: Long = 42,
        versionCode: Long = 8,
        versionName: String = "1.0",
        fileSize: Long = 1234,
        size: Long = 1234,
        checksum: String = "0123456789ABCDEF0123456789ABCDEF",
        path: String = APK_URL,
        alternate: String = "",
        bundleFields: String = "\"aab\":null,\"obb\":null",
        fileFields: String = "",
    ) = """
        {
          "id":$id,"package":"$packageName","name":"Open Maps","uname":"open-maps","size":$size,
          "icon":"https://pool.img.aptoide.com/store/icon.png","age":{"title":"Everyone"},
          "developer":{"name":"Open Publisher","privacy":"https://example.org/privacy"},
          "file":{"vercode":$versionCode,"vername":"$versionName","filesize":$fileSize,
                  "md5sum":"$checksum","path":"$path","path_alt":"$alternate"$fileFields},
          "stats":{"downloads":1000,"rating":{"avg":4.3}},
          "media":{"summary":"Open Maps summary","description":"Open Maps description","news":"Fixes",
                   "screenshots":[{"url":"https://pool.img.aptoide.com/store/shot.png","width":1280,"height":720},
                                  {"url":"https://pool.img.aptoide.com:nope/store/bad.png"},
                                  {"url":"https://example.org/image.png","width":720,"height":1280}]},
          $bundleFields
        }
    """.trimIndent()

    private companion object {
        const val PACKAGE_NAME = "app.open.maps"
        const val APK_URL = "https://pool.apk.aptoide.com/store/app-open-maps-8-42-0123456789abcdef0123456789abcdef.apk"
    }
}
