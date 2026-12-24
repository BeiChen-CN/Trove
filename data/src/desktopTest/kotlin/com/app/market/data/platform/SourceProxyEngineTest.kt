package com.app.market.data.platform

import com.app.market.data.remote.google.googlePlayDownloadClient
import com.app.market.data.remote.google.prepareGooglePlayDownload
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.ProxyProtocol
import com.app.market.domain.repository.SourceProxyRepository
import com.app.market.domain.repository.SourceProxySettings
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SourceProxyEngineTest {
    private class Settings(@Volatile private var value: SourceProxySettings) : SourceProxyRepository {
        override suspend fun current() = value
        override suspend fun save(settings: SourceProxySettings) { value = settings }
    }

    @Test
    fun routesConcurrentRequestsToTheSameCdnAndSwitchesWithoutRestart() = runBlocking {
        val origin = endpoint("origin")
        val proxy = endpoint("proxy")
        val url = "http://127.0.0.1:${origin.address.port}/redirect"
        val initial = SourceProxySettings(enabled = true, port = proxy.address.port, sources = setOf(AppSource.FDROID_CUSTOM))
        val settings = Settings(initial)
        try {
            createHttpClient(settings).use { client ->
                HttpClient(client.engine) {}.use { isolated ->
                    val proxied = async(ProxySource(AppSource.FDROID_CUSTOM)) { isolated.get(url).bodyAsText() }
                    val direct = async(ProxySource(AppSource.GITHUB)) { client.get(url).bodyAsText() }
                    assertEquals("proxy:absolute", proxied.await())
                    assertEquals("origin:relative", direct.await())

                    settings.save(initial.copy(sources = setOf(AppSource.GITHUB)))
                    assertEquals("proxy:absolute", withProxySource(AppSource.GITHUB) { client.get(url).bodyAsText() })
                    assertEquals("origin:relative", withProxySource(AppSource.FDROID_CUSTOM) { isolated.get(url).bodyAsText() })
                    settings.save(initial.copy(enabled = false))
                    assertEquals("origin:relative", withProxySource(AppSource.FDROID_CUSTOM) { client.get(url).bodyAsText() })
                }
            }
        } finally {
            origin.stop(0)
            proxy.stop(0)
        }
    }

    @Test
    fun socks5ReceivesTheUnresolvedCdnNameAndReturnsThePayload() = runBlocking {
        listener().use { server ->
            val exchange = async(Dispatchers.IO) {
                server.accept().use { socket ->
                    socket.soTimeout = 4_000
                    val input = DataInputStream(socket.getInputStream())
                    val output = socket.getOutputStream()
                    assertEquals(5, input.readUnsignedByte())
                    input.readNBytes(input.readUnsignedByte())
                    output.write(byteArrayOf(5, 0))
                    assertEquals(5, input.readUnsignedByte())
                    assertEquals(1, input.readUnsignedByte())
                    assertEquals(0, input.readUnsignedByte())
                    assertEquals(3, input.readUnsignedByte())
                    assertEquals("cdn.invalid", input.readNBytes(input.readUnsignedByte()).decodeToString())
                    assertEquals(8080, input.readUnsignedShort())
                    output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 80))
                    val request = input.bufferedReader()
                    assertEquals("GET /app.apk HTTP/1.1", request.readLine())
                    while (!request.readLine().isNullOrEmpty()) { /* skip headers */ }
                    output.write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: 3\r\n\r\napk".encodeToByteArray())
                }
            }
            val settings = Settings(SourceProxySettings(true, ProxyProtocol.SOCKS5, "127.0.0.1", server.localPort, setOf(AppSource.APKPURE)))
            HttpClient(SourceProxyEngineFactory(OkHttp, settings)) {}.use { client ->
                val result = withProxySource(AppSource.APKPURE) { client.get("http://cdn.invalid:8080/app.apk") }
                assertEquals("apk", result.bodyAsText())
            }
            exchange.await()
        }
    }

    @Test
    fun playCdnUsesConnectAndKeepsCredentialsOutOfTheTunnelHandshake() = runBlocking {
        listener().use { server ->
            val tunnel = async(Dispatchers.IO) {
                server.accept().use { socket ->
                    socket.soTimeout = 4_000
                    val input = socket.getInputStream().bufferedReader()
                    val headers = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    socket.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".encodeToByteArray())
                    headers
                }
            }
            val settings = Settings(SourceProxySettings(enabled = true, port = server.localPort, sources = setOf(AppSource.GOOGLE)))
            createHttpClient(settings).use { api ->
                api.googlePlayDownloadClient().use { secure ->
                    val url = "https://cdn.invalid/signed.apk?token=private".toHttpUrl()
                    assertFailsWith<IOException> {
                        secure.prepareGooglePlayDownload(url, url, "token=private").execute { it.status }
                    }
                }
            }
            val headers = tunnel.await()
            assertEquals("CONNECT cdn.invalid:443 HTTP/1.1", headers.first())
            assertFalse(headers.any { it.contains("private") || it.startsWith("Cookie:", true) })
        }
    }

    @Test
    fun hostMatchingRespectsDomainBoundariesForUnscopedRequests() {
        assertEquals(AppSource.GITHUB, sourceForHost("release-assets.githubusercontent.com"))
        assertEquals(AppSource.FDROID, sourceForHost("SEARCH.F-DROID.ORG."))
        assertEquals(AppSource.APKPURE, sourceForHost("d.apkpure.com"))
        assertEquals(AppSource.GOOGLE, sourceForHost("play.google.com"))
        assertNull(sourceForHost("notgithub.com"))
        assertNull(sourceForHost("play.google.com.example.org"))
    }

    private fun listener() = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 4_000 }

    private fun endpoint(label: String) = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/redirect") { exchange ->
            exchange.responseHeaders.add("Location", "/app.apk")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        createContext("/app.apk") { exchange ->
            val target = if (exchange.requestURI.isAbsolute) "absolute" else "relative"
            val body = "$label:$target".encodeToByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }
}
