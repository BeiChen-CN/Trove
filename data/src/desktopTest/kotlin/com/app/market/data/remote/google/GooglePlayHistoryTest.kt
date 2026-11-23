package com.app.market.data.remote.google

import com.app.market.domain.exception.MarketException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GooglePlayHistoryTest {
    @Test
    fun usesAnAnonymousRequestAndTreatsMissingHistoryAsEmpty() = runTest {
        val engine = MockEngine { request ->
            assertEquals("https://api.auroraoss.com/v1/exodus/org.mozilla.firefox/versions", request.url.toString())
            assertNull(request.headers[HttpHeaders.Authorization])
            assertNull(request.headers[HttpHeaders.Cookie])
            respond("", HttpStatusCode.NotFound)
        }
        HttpClient(engine) {
            defaultRequest {
                header(HttpHeaders.Authorization, "Bearer test")
                header(HttpHeaders.Cookie, "login=test")
            }
        }.use { client ->
            val history = GooglePlayHistory(client)
            try {
                assertTrue(history.versions("org.mozilla.firefox", 0).items.isEmpty())
                assertFailsWith<IllegalArgumentException> { history.versions("../other", 0) }
            } finally {
                history.close()
            }
        }
    }

    @Test
    fun sortsDeduplicatesAndPagesVersionCodesWithoutInventingDownloadUrls() {
        val rows = (1..25).joinToString(",") { code ->
            """{"versionCode":$code,"version":"v$code","date":"2026-11-${code.toString().padStart(2, '0')}T10:20:30Z"}"""
        }
        val text = """{"versions":[$rows,{"versionCode":25,"version":"older duplicate"},{"versionCode":0}]}"""
        val page = parseGooglePlayHistory(text, "org.mozilla.firefox", 0)
        assertEquals((25L downTo 6L).toList(), page.items.map { it.versionCode })
        assertEquals(20, page.nextOffset)
        assertTrue(page.items.all { it.downloadUrl.isEmpty() && it.size == 0L })
        assertEquals("v25", page.items.first().versionName)
        assertEquals((5L downTo 1L).toList(), parseGooglePlayHistory(text, "org.mozilla.firefox", 20).items.map { it.versionCode })
        assertNull(parseGooglePlayHistory(text, "org.mozilla.firefox", 20).nextOffset)
        assertFailsWith<MarketException> { parseGooglePlayHistory("{}", "org.mozilla.firefox", 0) }
    }

    @Test
    fun rejectsRedirectAndOversizedHistory() = runTest {
        var requests = 0
        HttpClient(MockEngine {
            when (++requests) {
                1 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.com/versions"))
                else -> respond("", headers = headersOf(HttpHeaders.ContentLength, (512 * 1024 + 1).toString()))
            }
        }).use { client ->
            val history = GooglePlayHistory(client)
            try {
                repeat(2) {
                    assertFailsWith<MarketException> { history.versions("org.mozilla.firefox", 0) }
                }
                assertEquals(2, requests)
            } finally {
                history.close()
            }
        }
    }
}
