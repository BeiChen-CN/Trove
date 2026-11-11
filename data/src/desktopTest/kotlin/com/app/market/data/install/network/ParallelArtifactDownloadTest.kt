package com.app.market.data.install.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ParallelArtifactDownloadTest {
    private lateinit var root: File
    private lateinit var client: HttpClient
    private val payload = ByteArray(SIZE) { ((it * 31 + it / 251) and 0xff).toByte() }
    private val requests = CopyOnWriteArrayList<ObservedRequest>()
    private var mode = Mode.NORMAL

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("parallel-artifact-test").toFile()
        client = HttpClient(MockEngine { request ->
            val range = request.headers[HttpHeaders.Range].orEmpty()
            val ifRange = request.headers[HttpHeaders.IfRange]
            requests.add(ObservedRequest(range, ifRange, request.headers[HttpHeaders.AcceptEncoding], request.headers["X-Token"]))
            val match = requireNotNull(Regex("bytes=(\\d+)-(\\d+)").matchEntire(range))
            val start = match.groupValues[1].toInt()
            val end = match.groupValues[2].toInt()
            val probe = range == "bytes=0-0"
            if (mode == Mode.IGNORE_ALL || (mode == Mode.IGNORE_PARTS && !probe)) {
                respond(payload, HttpStatusCode.OK)
            } else {
                val etag = when {
                    mode == Mode.WEAK -> "W/\"v1\""
                    mode == Mode.CHANGED && !probe -> "\"v2\""
                    else -> ETAG
                }
                val contentRange = if (mode == Mode.BAD_RANGE && !probe) {
                    "bytes $start-${end - 1}/$SIZE"
                } else {
                    "bytes $start-$end/$SIZE"
                }
                respond(
                    payload.copyOfRange(start, end + 1),
                    HttpStatusCode.PartialContent,
                    headersOf(HttpHeaders.ContentRange to listOf(contentRange), HttpHeaders.ETag to listOf(etag)),
                )
            }
        })
    }

    @AfterTest
    fun tearDown() {
        client.close()
        root.deleteRecursively()
    }

    @Test
    fun mergesRangesAndCleansStaging() = runBlocking {
        val target = target()
        val progress = mutableListOf<Long>()

        assertTrue(downloader().download(URL, headers(), target, SIZE.toLong(), 2) { progress.add(it) })

        assertContentEquals(payload, target.readBytes())
        assertFalse(staging(target).exists())
        assertEquals(setOf("bytes=0-0", "bytes=0-${HALF - 1}", "bytes=$HALF-${SIZE - 1}"), requests.map { it.range }.toSet())
        assertEquals(3, requests.size)
        assertTrue(requests.all { it.encoding == "identity" && it.token == "secret" })
        assertTrue(requests.filter { it.range != "bytes=0-0" }.all { it.ifRange == ETAG })
        assertTrue(progress.isNotEmpty())
        assertEquals(SIZE.toLong(), progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test
    fun ignoredProbeReturnsFallbackAndClearsStaging() = runBlocking {
        mode = Mode.IGNORE_ALL
        val target = target()
        seed(target, ETAG)

        assertFalse(download(target))

        assertEquals(listOf("bytes=0-0"), requests.map { it.range })
        assertFalse(target.exists())
        assertFalse(staging(target).exists())
    }

    @Test
    fun ignoredPartRangeReturnsFallbackAndClearsStaging() = runBlocking {
        mode = Mode.IGNORE_PARTS
        val target = target()

        assertFalse(download(target))

        assertTrue(requests.any { it.range != "bytes=0-0" })
        assertFalse(target.exists())
        assertFalse(staging(target).exists())
    }

    @Test
    fun changedEtagReturnsFallbackWithoutProducingArtifact() = runBlocking {
        mode = Mode.CHANGED
        val target = target()

        assertFalse(download(target))

        assertTrue(requests.any { it.range != "bytes=0-0" && it.ifRange == ETAG })
        assertFalse(target.exists())
        assertFalse(staging(target).exists())
    }

    @Test
    fun existingPartsResumeAtTheirOffsetsAndMerge() = runBlocking {
        val target = target()
        seed(target, ETAG)
        File(staging(target), "0.part").writeBytes(payload.copyOfRange(0, RESUME))
        File(staging(target), "1.part").writeBytes(payload.copyOfRange(HALF, SIZE))

        assertTrue(download(target))

        assertContentEquals(payload, target.readBytes())
        assertEquals(setOf("bytes=0-0", "bytes=$RESUME-${HALF - 1}"), requests.map { it.range }.toSet())
        assertEquals(2, requests.size)
        assertFalse(staging(target).exists())
    }

    @Test
    fun staleIdentityDiscardsOldPartsBeforeDownloading() = runBlocking {
        val target = target()
        seed(target, "\"old\"")
        File(staging(target), "0.part").writeBytes(ByteArray(RESUME) { 42 })

        assertTrue(download(target))

        assertContentEquals(payload, target.readBytes())
        assertTrue(requests.any { it.range == "bytes=0-${HALF - 1}" })
        assertFalse(staging(target).exists())
    }

    @Test
    fun identityIncludesFullUrlAndRequestHeadersWithoutStoringSecrets() {
        val identity = rangeIdentity(URL, headers(), SIZE.toLong(), 2, ETAG)
        assertFalse(identity.contains("secret"))
        assertTrue(identity != rangeIdentity("$URL-different", headers(), SIZE.toLong(), 2, ETAG))
        assertTrue(identity != rangeIdentity(URL, headers() + ("X-Token" to "different"), SIZE.toLong(), 2, ETAG))
    }

    @Test
    fun weakEtagReturnsFallbackAndDiscardsOldParts() = runBlocking {
        mode = Mode.WEAK
        val target = target()
        seed(target, ETAG)
        File(staging(target), "0.part").writeBytes(payload.copyOfRange(0, RESUME))

        assertFalse(download(target))

        assertEquals(listOf("bytes=0-0"), requests.map { it.range })
        assertFalse(target.exists())
        assertFalse(staging(target).exists())
    }

    @Test
    fun malformedPartContentRangeReturnsFallback() = runBlocking {
        mode = Mode.BAD_RANGE
        val target = target()

        assertFalse(download(target))

        assertTrue(requests.any { it.range != "bytes=0-0" })
        assertFalse(target.exists())
        assertFalse(staging(target).exists())
    }

    private suspend fun download(target: File): Boolean =
        downloader().download(URL, headers(), target, SIZE.toLong(), 2) { }

    private fun downloader() = ParallelArtifactDownload(client)
    private fun target() = File(root, "artifact.apk")
    private fun staging(target: File) = File(root, "${target.name}.ranges")
    private fun headers() = mapOf("X-Token" to "secret", "Range" to "bytes=1-2", "Accept-Encoding" to "gzip")
    private fun seed(target: File, etag: String) {
        staging(target).mkdirs()
        File(staging(target), "identity").writeText(rangeIdentity(URL, headers(), SIZE.toLong(), 2, etag))
    }

    private data class ObservedRequest(val range: String, val ifRange: String?, val encoding: String?, val token: String?)
    private enum class Mode { NORMAL, IGNORE_ALL, IGNORE_PARTS, CHANGED, WEAK, BAD_RANGE }

    private companion object {
        const val SIZE = 4 * 1024 * 1024
        const val HALF = SIZE / 2
        const val RESUME = 137 * 1024
        const val URL = "https://example.test/artifact.apk?token=temporary"
        const val ETAG = "\"v1\""
    }
}
