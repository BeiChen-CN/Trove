package com.app.market.data.remote.google

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GooglePlayWebApiTest {
    @Test
    fun searchUsesPublicPageAndReturnsOnlyVerifiedFirstPage() = runBlocking {
        var requests = 0
        val client = HttpClient(MockEngine { request ->
            requests++
            assertEquals("play.google.com", request.url.host)
            assertEquals("telegram", request.url.parameters["q"])
            respond("""<html><a href="/store/apps/details?id=org.telegram.messenger" aria-label="Telegram"></a><a aria-label="Telegram" href="/store/apps/details?id=org.telegram.messenger"></a></html>""")
        })
        try {
            val api = GooglePlayWebApi(client)
            val result = api.search("telegram", 0)
            assertEquals("org.telegram.messenger", result.items.single().packageName)
            assertEquals(AppSource.GOOGLE, result.items.single().source)
            assertEquals("", result.items.single().downloadBlockReason)
            assertEquals(0L, result.items.single().versionCode)
            assertFalse(result.hasMore)
            assertTrue(api.search("telegram", 1).items.isEmpty())
            assertEquals(1, requests)
        } finally { client.close() }
    }

    @Test
    fun detailVerifiesCanonicalIdentityAndParsesMetadata() = runBlocking<Unit> {
        val body = """<meta property="og:url" content="https://play.google.com/store/apps/details?id=org.telegram.messenger&amp;hl=en"><meta content="Telegram - Apps on Google Play" property="og:title"><meta property="og:description" content="Chat &amp; share"><meta property="og:image" content="https://play-lh.googleusercontent.com/icon">"""
        val client = HttpClient(MockEngine { respond(body, HttpStatusCode.OK) })
        try {
            val api = GooglePlayWebApi(client)
            val detail = api.detail("org.telegram.messenger")
            assertEquals("Telegram", detail.app.displayName)
            assertEquals("", detail.app.downloadBlockReason)
            assertEquals(0L, detail.app.versionCode)
            assertEquals("Chat & share", detail.introduction)
            assertFailsWith<MarketException> { api.detail("com.example.other") }
        } finally { client.close() }
    }

    @Test
    fun searchParsesTitleWithinAnchorAndRejectsUnrecognisedPage() {
        val page = parseGoogleSearch("""<a href="/store/apps/details?id=org.example.app&amp;hl=en"><span class="DdYX5">Example &amp; App</span></a>""")
        assertEquals("Example & App", page.items.single().displayName)
        assertFalse(page.hasMore)
        assertFailsWith<MarketException> { parseGoogleSearch("<html><a href=\"/store/search\">Search</a></html>") }
    }

    @Test
    fun rejectedAndChangedPagesAreErrors() = runBlocking<Unit> {
        val client = HttpClient(MockEngine { respond("blocked", HttpStatusCode.Forbidden) })
        try { assertFailsWith<MarketException> { GooglePlayWebApi(client).search("query", 0) } }
        finally { client.close() }
        assertFailsWith<MarketException> { parseGoogleDetail("<html>blocked</html>", "com.example.app") }
    }
}
