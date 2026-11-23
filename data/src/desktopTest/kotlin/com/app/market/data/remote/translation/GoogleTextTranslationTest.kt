package com.app.market.data.remote.translation

import com.app.market.domain.exception.MarketException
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
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoogleTextTranslationTest {
    @Test
    fun sendsOnlyProseAndRestoresMarkdown() = runBlocking {
        val original = "# Hello\r\n\r\nUse `run()` and [docs](https://example.org/a(b)).\n" +
            "![Image](https://example.org/a.png)\n```sh\nsecret --command\n```\nMore at https://example.org/help\n"
        var calls = 0
        val engine = MockEngine { request ->
            calls++
            assertEquals("translate.googleapis.com", request.url.host)
            assertEquals("/translate_a/single", request.url.encodedPath)
            assertEquals("zh-TW", request.url.parameters["tl"])
            assertNull(request.headers[HttpHeaders.Authorization])
            assertNull(request.headers[HttpHeaders.Cookie])
            val text = assertNotNull(request.url.parameters["q"])
            assertTrue(listOf("example.org", "run()", "secret --command", "\n").none(text::contains))
            respond(result(text.replace("Hello", "您好").replace("Use", "請使用")))
        }
        HttpClient(engine) {
            defaultRequest {
                header(HttpHeaders.Authorization, "Bearer unused")
                header(HttpHeaders.Cookie, "session=unused")
            }
        }.use { client ->
            withTranslation(client) { service ->
                assertEquals(original.replace("Hello", "您好").replace("Use", "請使用"), service.translate(original, "zh-TW"))
            }
        }
        assertEquals(1, calls)
    }

    @Test
    fun boundsChunksAndSkipsDocumentsWithoutProse() = runBlocking {
        var calls = 0
        HttpClient(MockEngine { request ->
            calls++
            val text = assertNotNull(request.url.parameters["q"])
            assertTrue(text.length <= 900)
            respond(result(text))
        }).use { client ->
            withTranslation(client) { service ->
                val code = "~~~text\nDo not translate\n~~~"
                assertEquals(code, service.translate(code, "en"))
                assertEquals(0, calls)
                val original = "Sentence with an emoji 👋 and a link [docs](https://example.org/guide).\n".repeat(55)
                assertEquals(original, service.translate(original, "en"))
                assertTrue(calls > 1)
                assertFailsWith<MarketException> { service.translate("x".repeat(24_001), "en") }
            }
        }
    }

    @Test
    fun rejectsMissingMarkersRedirectsAndPreservesCancellation() = runBlocking {
        var calls = 0
        HttpClient(MockEngine {
            when (++calls) {
                1 -> respond(result("Marker disappeared"))
                2 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.org/redirect"))
                else -> throw CancellationException("cancelled")
            }
        }).use { client ->
            withTranslation(client) { service ->
                assertFailsWith<MarketException> { service.translate("Use `run()`", "en") }
                assertFailsWith<MarketException> { service.translate("Hello", "en") }
                assertFailsWith<CancellationException> { service.translate("Hello", "en") }
            }
        }
        assertEquals(3, calls)
    }

    private suspend fun withTranslation(client: HttpClient, block: suspend (GoogleTextTranslation) -> Unit) {
        val service = GoogleTextTranslation(client)
        try {
            block(service)
        } finally {
            service.close()
        }
    }

    private fun result(text: String): String = "[[[${JsonPrimitive(text)}]]]"
}
