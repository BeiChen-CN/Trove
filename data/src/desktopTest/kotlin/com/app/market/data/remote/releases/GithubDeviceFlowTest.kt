package com.app.market.data.remote.releases

import com.app.market.domain.exception.MarketException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GithubDeviceFlowTest {
    private fun client(handler: (url: String, body: String) -> Pair<Int, String>): HttpClient =
        HttpClient(MockEngine { request ->
            val text = (request.body as? io.ktor.http.content.TextContent)?.text ?: ""
            val (status, response) = handler(request.url.toString(), text)
            respond(response, HttpStatusCode.fromValue(status), headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })

    @Test
    fun startParsesUserCodeIntervalAndExpiry() = runTest {
        val api = GithubDeviceFlow(client { _, _ ->
            200 to """{"user_code":"AB12-CD34","device_code":"dev-1","verification_uri":"https://github.com/login/device","interval":7,"expires_in":900}"""
        })
        val start = api.start()
        assertEquals("AB12-CD34", start.userCode)
        assertEquals("dev-1", start.deviceCode)
        assertEquals("https://github.com/login/device", start.verifyUrl)
        assertEquals(7, start.intervalSeconds)
        assertEquals(900, start.expiresIn)
    }

    @Test
    fun awaitTokenPollsUntilSuccessAndReturnsTokenWithLogin() = runTest {
        var polls = 0
        val api = GithubDeviceFlow(client { url, _ ->
            when {
                url.contains("/login/oauth/access_token") -> {
                    polls++
                    if (polls < 3) 200 to """{"error":"authorization_pending"}"""
                    else 200 to """{"access_token":"gho_t","token_type":"bearer"}"""
                }
                url.contains("/user") -> 200 to """{"login":"octocat"}"""
                else -> error("Unexpected URL $url")
            }
        })
        val start = GithubDeviceFlow.DeviceCodeStart("AB12-CD34", "dev-1", "https://github.com/login/device", 1, 60)
        val (token, login) = api.awaitToken(start) { }
        assertEquals("gho_t", token)
        assertEquals("octocat", login)
        assertEquals(3, polls)
    }

    @Test
    fun awaitTokenThrowsWhenAccessDenied() = runTest {
        val api = GithubDeviceFlow(client { url, _ ->
            if (url.contains("/login/oauth/access_token")) 200 to """{"error":"access_denied"}"""
            else error("Unexpected URL $url")
        })
        val start = GithubDeviceFlow.DeviceCodeStart("AB12-CD34", "dev-1", "https://github.com/login/device", 1, 60)
        val error = assertFailsWith<MarketException> { api.awaitToken(start) { } }
        assertTrue(error.message!!.contains("拒绝"))
    }

    @Test
    fun awaitTokenThrowsWhenCodeExpires() = runTest {
        val api = GithubDeviceFlow(client { url, _ ->
            if (url.contains("/login/oauth/access_token")) 200 to """{"error":"expired_token"}"""
            else error("Unexpected URL $url")
        })
        val start = GithubDeviceFlow.DeviceCodeStart("AB12-CD34", "dev-1", "https://github.com/login/device", 1, 60)
        assertFailsWith<MarketException> { api.awaitToken(start) { } }
    }
}
