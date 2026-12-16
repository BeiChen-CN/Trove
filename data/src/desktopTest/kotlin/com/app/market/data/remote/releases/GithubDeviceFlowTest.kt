package com.app.market.data.remote.releases

import com.app.market.domain.exception.MarketException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.ContentType
import io.ktor.http.parseQueryString
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GithubDeviceFlowTest {
    private fun client(handler: (url: String, body: String) -> Pair<Int, String>): HttpClient =
        HttpClient(MockEngine { request ->
            val text = if (request.url.host == "github.com") {
                assertEquals("application/json", request.headers[HttpHeaders.Accept])
                val form = request.body as FormDataContent
                assertEquals(ContentType.Application.FormUrlEncoded, form.contentType.withoutParameters())
                form.bytes().decodeToString()
            } else ""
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
    fun refusesMissingCodesInsteadOfDisplayingAnEmptyApprovalPrompt() = runTest {
        val api = GithubDeviceFlow(client { _, _ -> 200 to """{"error":"device_flow_disabled"}""" })
        assertFailsWith<MarketException> { api.start() }
        Unit
    }

    @Test
    fun preservesFormValuesAndWaitsTheLongerIntervalAfterSlowDown() = runTest {
        var polls = 0
        val api = GithubDeviceFlow(client { url, body ->
            when {
                url.endsWith("/login/device/code") -> {
                    assertEquals("read:user", parseQueryString(body)["scope"])
                    200 to """{"user_code":"ABCD-1234","device_code":"a+b&c","interval":2,"expires_in":11}"""
                }
                url.endsWith("/login/oauth/access_token") -> {
                    assertEquals("a+b&c", parseQueryString(body)["device_code"])
                    if (++polls == 1) 200 to """{"error":"slow_down"}""" else 200 to """{"access_token":"test"}"""
                }
                url.endsWith("/user") -> 200 to """{"login":"octocat"}"""
                else -> error("Unexpected URL")
            }
        })
        val seconds = mutableListOf<Int>()
        assertEquals("octocat", api.awaitToken(api.start()) { seconds.add(it) }.second)
        assertEquals((1..9).toList(), seconds)
        assertEquals(2, polls)
    }

    @Test
    fun closingDialogCancelsPendingApprovalBeforeTheNextRequest() = runTest {
        var polls = 0
        val api = GithubDeviceFlow(client { _, _ -> polls++; 200 to """{"error":"authorization_pending"}""" })
        val start = GithubDeviceFlow.DeviceCodeStart("AB12-CD34", "dev-1", "https://github.com/login/device", 3, 60)
        val firstPollFinished = CompletableDeferred<Unit>()
        val job = launch { api.awaitToken(start) { if (it == 4) firstPollFinished.complete(Unit) } }
        firstPollFinished.await()
        job.cancelAndJoin()
        assertEquals(1, polls)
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
