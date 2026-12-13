package com.app.market.data.remote.translation

import com.app.market.data.local.BackupPreferencesDataSource
import com.app.market.data.local.BooleanPreferenceKey
import com.app.market.data.local.PreferenceChanges
import com.app.market.data.local.StringPreferenceKey
import com.app.market.data.store.SettingsBackupRepositoryImpl
import com.app.market.domain.exception.MarketException
import com.app.market.domain.repository.TranslationProvider
import com.app.market.domain.repository.TranslationRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranslationProvidersTest {
    @Test
    fun microsoftUsesRegionalAndGlobalHeadersAndChineseScripts() = runBlocking {
        HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("api.cognitive.microsofttranslator.com", request.url.host)
            assertEquals("/translate", request.url.encodedPath)
            assertEquals("3.0", request.url.parameters["api-version"])
            assertEquals("azure-private", request.headers["Ocp-Apim-Subscription-Key"])
            assertNull(request.headers[HttpHeaders.Authorization])
            val text = Json.parseToJsonElement((request.body as TextContent).text)
                .jsonArray.single().jsonObject.getValue("Text").jsonPrimitive.content
            assertFalse(text.contains("run()"))
            assertFalse(request.url.toString().contains("azure-private"))
            val result = when (request.url.parameters["to"]) {
                "zh-Hans" -> {
                    assertEquals("eastus", request.headers["Ocp-Apim-Subscription-Region"])
                    text.replace("Use", "使用")
                }
                "zh-Hant" -> {
                    assertNull(request.headers["Ocp-Apim-Subscription-Region"])
                    text.replace("Use", "請使用")
                }
                else -> error("Unexpected target")
            }
            respond("""[{"translations":[{"text":${JsonPrimitive(result)}}]}]""")
        }).use { client ->
            withTranslation(client) { service ->
                service.configure(TranslationProvider.MICROSOFT, "azure-private", region = "EastUS")
                assertEquals("使用 `run()`", service.translate("Use `run()`", "zh-CN", service.settings.first()))
                service.configure(TranslationProvider.MICROSOFT)
                assertEquals("請使用 `run()`", service.translate("Use `run()`", "zh-TW", service.settings.first()))
            }
        }
    }

    @Test
    fun compatibleAiBindsKeyToEndpointAndKeepsProtectedMarkdownLocal() = runBlocking {
        val preferences = TranslationMemoryPreferences()
        val base = "https://chat.example:8443/openai/v1"
        var requests = 0
        HttpClient(MockEngine { request ->
            requests++
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("$base/chat/completions", request.url.toString())
            assertEquals("Bearer ai-private", request.headers[HttpHeaders.Authorization])
            assertNull(request.headers["Ocp-Apim-Subscription-Key"])
            val body = (request.body as TextContent).text
            assertTrue(listOf("ai-private", "azure-private", "example.org", "secretCode").none(body::contains))
            val json = Json.parseToJsonElement(body).jsonObject
            assertEquals("my-model", json.getValue("model").jsonPrimitive.content)
            val messages = json.getValue("messages").jsonArray
            assertEquals("system", messages.first().jsonObject.getValue("role").jsonPrimitive.content)
            assertTrue(messages.first().jsonObject.getValue("content").jsonPrimitive.content.contains("zh-TW"))
            assertEquals("user", messages.last().jsonObject.getValue("role").jsonPrimitive.content)
            val text = messages.last().jsonObject.getValue("content").jsonPrimitive.content.replace("Read", "閱讀")
            respond("""{"choices":[{"message":{"content":${JsonPrimitive(text)}},"finish_reason":"stop"}]}""")
        }).use { client ->
            withTranslation(client, preferences) { service ->
                val initial = service.settings.first()
                service.configure(TranslationProvider.MICROSOFT, "azure-private")
                service.configure(TranslationProvider.AI, "ai-private", endpoint = "$base/", model = "my-model")
                assertFailsWith<MarketException> { service.translate("Private", "en", initial) }
                assertFailsWith<IllegalArgumentException> {
                    service.configure(TranslationProvider.AI, endpoint = "https://other.example/v1", model = "my-model")
                }
                val backup = SettingsBackupRepositoryImpl(preferences).export()
                assertTrue(listOf("azure-private", "ai-private", "chat.example").none(backup::contains))
            }
            withTranslation(client, preferences) { service ->
                val saved = service.settings.first()
                assertEquals(TranslationProvider.AI, saved.provider)
                assertFalse(saved.toString().contains("private"))
                assertEquals(0, requests)
                val text = "Read [docs](https://example.org)\n`secretCode()`"
                assertEquals(text.replace("Read", "閱讀"), service.translate(text, "zh-TW", saved))
                service.configure(TranslationProvider.AI, "ai-private", endpoint = "$base/chat/completions", model = "my-model")
                assertEquals("閱讀", service.translate("Read", "zh-TW", service.settings.first()))
                val before = service.settings.first()
                service.configure(TranslationProvider.AI, "rotated", endpoint = before.endpoint, model = before.model)
                assertNotEquals(before, service.settings.first())
                assertFailsWith<MarketException> { service.translate("Private", "en", before) }
                service.forget(TranslationProvider.AI)
                val after = service.settings.first()
                assertEquals(TranslationProvider.GOOGLE, after.provider)
                assertFalse(after.hasAiKey)
                assertTrue(after.hasMicrosoftKey)
                assertFailsWith<IllegalArgumentException> {
                    service.configure(TranslationProvider.AI, endpoint = before.endpoint, model = before.model)
                }
            }
        }
        assertEquals(2, requests)
    }

    @Test
    fun invalidSettingsDoNotSwitchProvidersOrSendText() = runBlocking {
        HttpClient(MockEngine { throw AssertionError("Unexpected network request") }).use { client ->
            withTranslation(client) { service ->
                val original = service.settings.first()
                for (url in listOf("", "http://example.org/v1", "https://user@example.org", "https://example.org:65536",
                    "https://example.org/?key=test", "https://example.org/path#key", "https://example.org/../v1")) {
                    assertFailsWith<IllegalArgumentException> {
                        service.configure(TranslationProvider.AI, "key", endpoint = url, model = "test")
                    }
                }
                val url = "https://example.org/v1"
                assertFailsWith<IllegalArgumentException> { service.configure(TranslationProvider.AI, endpoint = url, model = "test") }
                assertFailsWith<IllegalArgumentException> { service.configure(TranslationProvider.AI, "key", endpoint = url) }
                assertFailsWith<IllegalArgumentException> { service.configure(TranslationProvider.MICROSOFT) }
                assertFailsWith<IllegalArgumentException> { service.configure(TranslationProvider.MICROSOFT, "key\r\nInjected: value") }
                assertEquals(original, service.settings.first())
            }
        }
    }

    @Test
    fun aiFailsClosedOnRedirectsTruncationAndLostMarkers() = runBlocking {
        var requests = 0
        HttpClient(MockEngine {
            when (++requests) {
                1 -> respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://other.example"))
                2 -> respond("""{"choices":[{"finish_reason":"length","message":{"content":"partial"}}]}""")
                3 -> respond("""{"choices":[{"message":{"content":"missing markers"}}]}""")
                else -> respond("api-private", HttpStatusCode.Unauthorized)
            }
        }).use { client ->
            withTranslation(client) { service ->
                service.configure(TranslationProvider.AI, "api-private", endpoint = "https://example.org/v1", model = "test")
                val active = service.settings.first()
                for (text in listOf("Redirect", "Partial", "Read `code`", "Unauthorized")) {
                    val error = assertFailsWith<MarketException> { service.translate(text, "en", active) }
                    assertFalse(error.toString().contains("api-private"))
                }
            }
        }
        assertEquals(4, requests)
    }
}

internal suspend fun withTranslation(
    client: HttpClient,
    preferences: BackupPreferencesDataSource = TranslationMemoryPreferences(),
    block: suspend (TranslationRepository) -> Unit,
) {
    val service = TranslationRepositoryImpl(client, preferences)
    try {
        block(service)
    } finally {
        service.close()
    }
}

private class TranslationMemoryPreferences : BackupPreferencesDataSource {
    private val strings = mutableMapOf<StringPreferenceKey, MutableStateFlow<String?>>()
    override fun observe(key: StringPreferenceKey) = strings.getOrPut(key) { MutableStateFlow(null) }
    override fun observe(key: BooleanPreferenceKey) = flowOf(key.default)
    override suspend fun snapshot(namespace: String) = strings.entries.filter { it.key.namespace == namespace }
        .mapNotNull { (key, state) -> state.value?.let { key.name to it } }.toMap()

    override suspend fun update(namespace: String, changes: PreferenceChanges) {
        changes.requireNamespace(namespace)
        changes.strings.forEach { (key, value) -> observe(key).value = value }
    }
}
