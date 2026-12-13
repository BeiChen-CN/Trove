package com.app.market.data.install.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SingleArtifactDownloadTest {
    private val url = "https://example.test/package.apk"
    private val original = ByteArray(300_000) { (it % 251).toByte() }
    private val replacement = ByteArray(original.size) { ((it + 19) % 251).toByte() }

    @Test
    fun cancellationPersistsStrongValidatorAndResumesWithIfRange() = runBlocking {
        val root = Files.createTempDirectory("single-artifact").toFile()
        val target = root.resolve("artifact")
        val requests = mutableListOf<Pair<String?, String?>>()
        val client = HttpClient(MockEngine { request ->
            val range = request.headers[HttpHeaders.Range]
            requests += range to request.headers[HttpHeaders.IfRange]
            if (range == null) respond(original, HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"v1\""))
            else {
                val offset = range.removePrefix("bytes=").removeSuffix("-").toInt()
                respond(original.copyOfRange(offset, original.size), HttpStatusCode.PartialContent,
                    headersOf(HttpHeaders.ETag to listOf("\"v1\""), HttpHeaders.ContentRange to listOf("bytes $offset-${original.size - 1}/${original.size}")))
            }
        })
        try {
            prepareStagingIdentity(target, url, emptyMap(), original.size.toLong(), "")
            val downloader = SingleArtifactDownload(client)
            assertFailsWith<CancellationException> {
                downloader.download(url, emptyMap(), target, original.size.toLong()) { if (it > 0) throw CancellationException() }
            }
            val metadata = root.resolve("artifact.single-etag").readBytes().toString(Charsets.ISO_8859_1)
            assertTrue(!metadata.contains(url), "续传元数据不应保存明文下载地址")
            val offset = target.length()
            assertTrue(offset in 1 until original.size.toLong())
            downloader.download(url, emptyMap(), target, original.size.toLong()) { }
            assertEquals("bytes=$offset-" to "\"v1\"", requests.last())
            assertContentEquals(original, target.readBytes())
        } finally { client.close(); root.deleteRecursively() }
    }

    @Test
    fun rotatedAppchinaSignatureResumesButAChangedResourceDoesNot() = runBlocking {
        val gateway = "https://mobile.d.appchina.com/McDonald/e/7721802/app"
        for (changePath in listOf(false, true)) {
            val root = Files.createTempDirectory("appchina-resume").toFile()
            val target = root.resolve("app.apk")
            var requestCount = 0
            val client = HttpClient(MockEngine { request ->
                if (request.url.toString() == gateway) {
                    requestCount++
                    val path = if (changePath && requestCount > 1) "other" else "same"
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location,
                        "http://qn.yingyonghui.com/apk/$path?sign=$requestCount&t=$requestCount&attname=app.apk"))
                } else if (requestCount == 1) {
                    respond(original, HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"apk\""))
                } else {
                    val offset = target.length().toInt()
                    assertEquals("bytes=$offset-", request.headers[HttpHeaders.Range])
                    assertEquals("\"apk\"", request.headers[HttpHeaders.IfRange])
                    respond(original.copyOfRange(offset, original.size), HttpStatusCode.PartialContent,
                        headersOf(HttpHeaders.ETag to listOf("\"apk\""), HttpHeaders.ContentRange to listOf("bytes $offset-${original.lastIndex}/${original.size}")))
                }
            })
            try {
                val size = original.size.toLong()
                prepareStagingIdentity(target, gateway, emptyMap(), size, "")
                val downloader = SingleArtifactDownload(client)
                assertFailsWith<CancellationException> {
                    downloader.download(gateway, emptyMap(), target, size) { if (it > 0) throw CancellationException() }
                }
                if (changePath) {
                    assertFailsWith<StaleSingleArtifact> { downloader.download(gateway, emptyMap(), target, size) {} }
                } else {
                    downloader.download(gateway, emptyMap(), target, size) {}
                    assertContentEquals(original, target.readBytes())
                }
            } finally { client.close(); root.deleteRecursively() }
        }
    }

    @Test
    fun oldStagingWithoutValidatorRestartsAndWeakValidatorNeverResumes() = runBlocking {
        val root = Files.createTempDirectory("single-artifact").toFile()
        val target = root.resolve("artifact")
        val ranges = mutableListOf<String?>()
        val client = HttpClient(MockEngine { request ->
            ranges += request.headers[HttpHeaders.Range]
            respond(replacement, HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "W/\"v1\""))
        })
        try {
            prepareStagingIdentity(target, url, emptyMap(), original.size.toLong(), "")
            target.writeBytes(original.copyOf(100))
            val downloader = SingleArtifactDownload(client)
            assertFailsWith<CancellationException> {
                downloader.download(url, emptyMap(), target, original.size.toLong()) { if (it > 0) throw CancellationException() }
            }
            downloader.download(url, emptyMap(), target, original.size.toLong()) { }
            assertEquals(2, ranges.size)
            assertTrue(ranges.all { it == null })
            assertContentEquals(replacement, target.readBytes())
        } finally { client.close(); root.deleteRecursively() }
    }

    @Test
    fun ignoredRangeAndChangedIdentityDiscardOldBytes() = runBlocking {
        val root = Files.createTempDirectory("single-artifact").toFile()
        val target = root.resolve("artifact")
        val ranges = mutableListOf<String?>()
        val client = HttpClient(MockEngine { request ->
            ranges += request.headers[HttpHeaders.Range]
            respond(replacement, HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"v2\""))
        })
        try {
            prepareStagingIdentity(target, url, emptyMap(), original.size.toLong(), "")
            val downloader = SingleArtifactDownload(client)
            assertFailsWith<CancellationException> { downloader.download(url, emptyMap(), target, original.size.toLong()) { if (it > 0) throw CancellationException() } }
            val before = target.readBytes()
            assertFailsWith<StaleSingleArtifact> { downloader.download(url, emptyMap(), target, original.size.toLong()) { } }
            assertContentEquals(before, target.readBytes())
            prepareStagingIdentity(target, url, mapOf("Authorization" to "new"), original.size.toLong(), "")
            downloader.download(url, mapOf("Authorization" to "new"), target, original.size.toLong()) { }
            assertNull(ranges.last())
            assertContentEquals(replacement, target.readBytes())
        } finally { client.close(); root.deleteRecursively() }
    }

    @Test
    fun changedEtagOrMalformedRangeRejectsBeforeAppending() = runBlocking {
        for (badRange in listOf(false, true)) {
            val root = Files.createTempDirectory("single-artifact").toFile()
            val target = root.resolve("artifact")
            val client = HttpClient(MockEngine { request ->
                val range = request.headers[HttpHeaders.Range]
                if (range == null) respond(original, HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"v1\""))
                else {
                    val offset = range.removePrefix("bytes=").removeSuffix("-").toInt()
                    respond(replacement.copyOfRange(offset, replacement.size), HttpStatusCode.PartialContent,
                        headersOf(HttpHeaders.ETag to listOf(if (badRange) "\"v1\"" else "\"v2\""),
                            HttpHeaders.ContentRange to listOf(if (badRange) "bytes $offset-${replacement.size - 2}/${replacement.size}" else "bytes $offset-${replacement.size - 1}/${replacement.size}")))
                }
            })
            try {
                prepareStagingIdentity(target, url, emptyMap(), original.size.toLong(), "")
                val downloader = SingleArtifactDownload(client)
                assertFailsWith<CancellationException> { downloader.download(url, emptyMap(), target, original.size.toLong()) { if (it > 0) throw CancellationException() } }
                val before = target.readBytes()
                assertFailsWith<StaleSingleArtifact> { downloader.download(url, emptyMap(), target, original.size.toLong()) { } }
                assertContentEquals(before, target.readBytes())
            } finally { client.close(); root.deleteRecursively() }
        }
    }
}
