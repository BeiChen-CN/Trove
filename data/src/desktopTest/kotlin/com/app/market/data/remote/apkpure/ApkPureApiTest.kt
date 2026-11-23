package com.app.market.data.remote.apkpure

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApkPureApiTest {
    @Test
    fun searchParsesListingsAndKeepsRequestsAnonymous() = runBlocking {
        val html = """
            <script type="application/ld+json">{"@type":"ItemList","itemListElement":[
              {"@type":"ListItem","item":{"name":"Open Media","url":"$LISTING"}},
              {"@type":"ListItem","item":{"name":"External","url":"https://apkpure.com.example/open-media/org.example.other"}}
            ]}</script>
            <a class="search-title" href="$LISTING" title="Duplicate"></a>
            <a class="search-title" href="/open-reader/org.example.reader" title="Read &amp; Listen">
              <img data-original="https://image.winudf.com/reader.png" />
            </a>
            <a class="search-title" data-dt-app="org.example.other" href="/wrong/org.example.wrong" title="Wrong"></a>
            <a href="/recommended/org.example.recommended" class="dt-similar-item" title="Recommended"></a>
            <link rel="next" href="/search?q=media+%26+reader&amp;page=2">
        """.trimIndent()
        var requests = 0
        withApi(MockEngine { request ->
            assertEquals("apkpure.com", request.url.host)
            assertEquals("https", request.url.protocol.name)
            assertEquals("/search", request.url.encodedPath)
            assertEquals("media & reader", request.url.parameters["q"])
            assertNull(request.headers[HttpHeaders.Authorization])
            assertNull(request.headers[HttpHeaders.Cookie])
            assertEquals(if (requests++ == 0) null else "2", request.url.parameters["page"])
            respond(html, headers = HTML)
        }) { api ->
            val first = api.search(" media & reader ", 0)
            assertEquals(listOf(PACKAGE, "org.example.reader"), first.items.map { it.packageName })
            assertEquals("Open Media", first.items[0].displayName)
            assertEquals(LISTING, first.items[0].openLink)
            assertEquals("Read & Listen", first.items[1].displayName)
            assertEquals("https://image.winudf.com/reader.png", first.items[1].icon)
            assertTrue(first.items.all { it.source == AppSource.APKPURE && it.downloadBlockReason.isNotBlank() })
            assertTrue(first.hasMore)
            assertFalse(api.search("media & reader", 1).hasMore)
        }
        assertEquals(2, requests)
    }

    @Test
    fun emptySearchAndUnknownMarkupAreDistinct() = runBlocking {
        withApi(MockEngine { respond("<div class=\"search-empty\"></div>", headers = HTML) }) { api ->
            assertTrue(api.search("open media", 0).items.isEmpty())
            assertFalse(api.search("open media", 0).hasMore)
        }
        withApi(MockEngine { error("Unexpected request") }) { api ->
            assertTrue(api.search("", 0).items.isEmpty())
            assertTrue(api.search("open media", -1).items.isEmpty())
            assertTrue(api.search("open media", 50).items.isEmpty())
            assertFailsWith<MarketException> { api.search("x".repeat(257), 0) }
        }
        withApi(MockEngine { respond("<html><title>Unexpected page</title></html>", headers = HTML) }) { api ->
            assertFailsWith<MarketException> { api.search("open media", 0) }
        }
    }

    @Test
    fun detailCombinesCanonicalSchemaAndMatchingRelease() = runBlocking {
        withApi(MockEngine { request ->
            assertEquals(LISTING, request.url.toString())
            respond(detailHtml(), headers = HTML)
        }) { api ->
            val detail = api.detail(PACKAGE, LISTING)
            assertEquals(PACKAGE, detail.app.packageName)
            assertEquals("Open Media", detail.app.displayName)
            assertEquals(AppSource.APKPURE, detail.app.source)
            assertEquals("Open Publisher", detail.app.publisherName)
            assertEquals("1.2.3", detail.app.versionName)
            assertEquals(10203, detail.app.versionCode)
            assertEquals(12426276, detail.app.apkSize)
            assertEquals(4.5, detail.app.ratingScore)
            assertEquals("https://image.winudf.com/open-media/icon.png", detail.app.icon)
            assertEquals("Utilities", detail.category)
            assertEquals(22000, detail.downloadCount)
            assertEquals("Open & play", detail.brief)
            assertEquals("An open media player.", detail.introduction)
            assertEquals(listOf("https://image.winudf.com/open-media/screen.jpg"), detail.screenshots.map { it.url })
            assertEquals(LISTING, detail.app.openLink)
            assertTrue(detail.app.downloadBlockReason.contains("did not verify"))
            assertFailsWith<MarketException> { api.downloadMeta(detail.app) }
            assertFailsWith<MarketException> { api.downloadMeta(detail.app.copy(downloadBlockReason = "")) }
        }
    }

    @Test
    fun detailResolvesMissingHintUsingExactPackage() = runBlocking {
        val paths = mutableListOf<String>()
        withApi(MockEngine { request ->
            paths += request.url.encodedPath
            val body = if (request.url.encodedPath == "/search") {
                assertEquals(PACKAGE, request.url.parameters["q"])
                """
                    <a class="search-title" href="/other/org.example.other">Other</a>
                    <a class="search-title" href="$LISTING">Open Media</a>
                """.trimIndent()
            } else detailHtml()
            respond(body, headers = HTML)
        }) { api ->
            assertEquals(LISTING, api.detail(PACKAGE, "").app.openLink)
        }
        assertEquals(listOf("/search", "/open-media/$PACKAGE"), paths)
    }

    @Test
    fun detailRejectsUnsafeHintsAndPackageConfusion() = runBlocking {
        withApi(MockEngine { error("Unexpected request") }) { api ->
            for (hint in listOf(
                "https://apkpure.com.example/open-media/$PACKAGE",
                "https://apkpure.com@other.example/open-media/$PACKAGE",
                "https://apkpure.com:8443/open-media/$PACKAGE",
                "$LISTING?redirect=https://example.org",
                "$LISTING/download",
                "http://apkpure.com/open-media/$PACKAGE",
                "https://apkpure.com/other/org.example.other",
            )) {
                assertFailsWith<MarketException>(hint) { api.detail(PACKAGE, hint) }
            }
        }
        withApi(MockEngine {
            respond(detailHtml().replace("href=\"$LISTING\"", "href=\"$APKPURE_ORIGIN/other/org.example.other\""), headers = HTML)
        }) { api ->
            assertFailsWith<MarketException> { api.detail(PACKAGE, LISTING) }
        }
    }

    @Test
    fun blocksBundlesAndConflictingOrUnknownReleaseMetadata() = runBlocking {
        for (format in listOf("XAPK", "APKS", "AAB", "ZIP", "OTHER")) {
            withApi(MockEngine { respond(detailHtml(format), headers = HTML) }) { api ->
                val app = api.detail(PACKAGE, LISTING).app
                assertEquals(LISTING, app.openLink)
                assertEquals(0, app.apkSize)
                assertEquals(format != "OTHER", app.downloadBlockReason.contains("bundle"))
                assertFailsWith<MarketException> { api.downloadMeta(app) }
            }
        }
        for (html in listOf(
            detailHtml().replace("data-dt-version=\"1.2.3\"", "data-dt-version=\"1.2.4\""),
            detailHtml().replace("data-dt-package_name=\"$PACKAGE\"", "data-dt-package_name=\"org.example.other\""),
            detailHtml() + "<a class=\"dt-main-download-btn\"></a>",
        )) {
            withApi(MockEngine { respond(html, headers = HTML) }) { api ->
                val app = api.detail(PACKAGE, LISTING).app
                assertEquals(0, app.versionCode)
                assertEquals(0, app.apkSize)
                assertFailsWith<MarketException> { api.downloadMeta(app) }
            }
        }
    }

    @Test
    fun terminalFailuresAreReportedWithoutRedirectingOrRetrying() = runBlocking {
        var requests = 0
        withApi(MockEngine {
            requests++
            respond("", HttpStatusCode.Forbidden, headersOf("Cf-Mitigated", "challenge"))
        }) { api ->
            assertTrue(assertFailsWith<MarketException> { api.search("open media", 0) }.message.orEmpty().contains("403"))
        }
        withApi(MockEngine {
            requests++
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.org/other"))
        }) { api ->
            assertTrue(assertFailsWith<MarketException> { api.detail(PACKAGE, LISTING) }.message.orEmpty().contains("302"))
        }
        withApi(MockEngine { respond("<form id=\"challenge-form\"></form>", headers = HTML) }) { api ->
            assertTrue(assertFailsWith<MarketException> { api.search("open media", 0) }.message.orEmpty().contains("challenge"))
        }
        assertEquals(2, requests)
    }

    @Test
    fun rejectsOversizedAndNonHtmlResponses() = runBlocking {
        withApi(MockEngine { respond(" ".repeat(2 * 1024 * 1024 + 1), headers = HTML) }) { api ->
            assertTrue(assertFailsWith<MarketException> { api.search("open media", 0) }.message.orEmpty().contains("too large"))
        }
        withApi(MockEngine { respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json")) }) { api ->
            assertTrue(assertFailsWith<MarketException> { api.search("open media", 0) }.message.orEmpty().contains("content type"))
        }
    }

    @Test
    fun cancellationPropagates() = runBlocking {
        withApi(MockEngine { throw CancellationException("cancel metadata request") }) { api ->
            assertFailsWith<CancellationException> { api.search("open media", 0) }
            assertFailsWith<CancellationException> { api.detail(PACKAGE, LISTING) }
        }
    }

    private suspend fun withApi(engine: MockEngine, block: suspend (ApkPureApi) -> Unit) {
        val client = HttpClient(engine) {
            expectSuccess = true
            defaultRequest {
                header(HttpHeaders.Authorization, "Bearer fixture")
                header(HttpHeaders.Cookie, "session=fixture")
            }
        }
        try {
            block(ApkPureApi(client))
        } finally {
            client.close()
            engine.close()
        }
    }

    private fun detailHtml(format: String = "APK") = """
        <link rel="canonical" href="$LISTING">
        <meta name="description" content="Open &amp; play">
        <script type="application/ld+json">[
          {"@type":"WebSite","name":"APKPure"},
          {"@type":"MobileApplication","name":"Open Media","description":"An open media player.",
           "version":"1.2.3","applicationSubCategory":"Utilities","publisher":{"name":"Open Publisher"},
           "aggregateRating":{"ratingValue":"9.0","bestRating":10},
           "interactionStatistic":{"interactionType":"http://schema.org/DownloadAction","userInteractionCount":22000},
           "screenshot":[{"url":"https://image.winudf.com/open-media/screen.jpg"},
                         {"url":"https://image.winudf.com@other.example/unsafe.jpg"}]}
        ]</script>
        <img alt="Open Media icon" src="https://image.winudf.com/open-media/icon.png">
        <a class="btn normal-download-btn da dt-main-download-btn" data-dt-package_name="$PACKAGE"
           data-dt-apkid="b/$format/b3JnLmV4YW1wbGUubWVkaWFfMTAyMDNfMTIzNGFiY2Q" data-dt-version="1.2.3"
           data-dt-file_size="12426276" data-dt-version_code="10203" href="$LISTING/download">Download</a>
    """.trimIndent()

    private companion object {
        const val PACKAGE = "org.example.media"
        const val LISTING = "$APKPURE_ORIGIN/open-media/$PACKAGE"
        val HTML = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8")
    }
}
