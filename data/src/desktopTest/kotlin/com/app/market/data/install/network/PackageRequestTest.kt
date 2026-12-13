package com.app.market.data.install.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PackageRequestTest {
    private val gateway = "https://mobile.d.appchina.com/McDonald/e/7721802/package_3220.1"
    private val cdn = "qn.yingyonghui.com/apk/7721802/data?sign=a%2Bb&t=123&attname=app.apk"

    @Test
    fun upgradesAppchinaGetAndPreservesRangeAndSignedQuery() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            when (request.url.toString()) {
                gateway -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://$cdn"))
                "https://$cdn" -> {
                    assertEquals("bytes=4-", request.headers[HttpHeaders.Range])
                    assertEquals("\"v1\"", request.headers[HttpHeaders.IfRange])
                    assertNull(request.headers[HttpHeaders.Authorization])
                    assertNull(request.headers[HttpHeaders.Cookie])
                    respond("rest", HttpStatusCode.PartialContent)
                }
                else -> error("Unexpected target")
            }
        })
        try {
            val body = client.getPackage(gateway, {
                header(HttpHeaders.Range, "bytes=4-")
                header(HttpHeaders.IfRange, "\"v1\"")
                header(HttpHeaders.Authorization, "test")
                header(HttpHeaders.Cookie, "test=value")
            }) { it.bodyAsText() }
            assertEquals("rest", body)
        } finally {
            client.close()
        }
    }

    @Test
    fun rejectsUnrelatedGatewaysAndLookalikeHosts() = runBlocking {
        for ((from, to) in listOf(
            gateway to "http://qn.yingyonghui.com.example.org/apk/file",
            gateway to "http://qn.yingyonghui.com@other.example/apk/file",
            "https://example.org/download" to "http://$cdn",
        )) {
            val client = HttpClient(MockEngine { request ->
                assertEquals(from, request.url.toString())
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, to))
            })
            try {
                assertEquals(HttpStatusCode.Found, client.getPackage(from, {}) { it.status })
            } finally {
                client.close()
            }
        }
    }
}
