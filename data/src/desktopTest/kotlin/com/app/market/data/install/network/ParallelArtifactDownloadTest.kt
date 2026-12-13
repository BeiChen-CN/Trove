package com.app.market.data.install.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import com.app.market.domain.model.download.DownloadRange
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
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
    private var redirectDestination = RESOLVED_A

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("parallel-artifact-test").toFile()
        client = HttpClient(MockEngine { request ->
            val range = request.headers[HttpHeaders.Range].orEmpty()
            val ifRange = request.headers[HttpHeaders.IfRange]
            requests.add(ObservedRequest(range, ifRange, request.headers[HttpHeaders.AcceptEncoding], request.headers["X-Token"], request.url.toString()))
            if (mode == Mode.REDIRECT || mode == Mode.REDIRECT_PART) {
                if (request.url.toString() == URL) {
                    val destination = if (mode == Mode.REDIRECT_PART && range == "bytes=$HALF-${SIZE - 1}") RESOLVED_B else redirectDestination
                    return@MockEngine respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, destination))
                }
            }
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
                val body = payload.copyOfRange(start, end + 1)
                if (mode == Mode.REDIRECT_PART && request.url.toString() == RESOLVED_B) {
                    body[0] = (body[0].toInt() xor 0xff).toByte()
                }
                respond(
                    body,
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
    fun rangeSnapshotsShowRestoredOffsetsAndCommittedCompletion() = runBlocking {
        val target = target()
        seedProgress(target, ETAG, RESUME.toLong(), 0L)
        val snapshots = mutableListOf<List<DownloadRange>>()
        withContext(RangeObserver { snapshots.add(it) }) { assertTrue(download(target)) }
        assertEquals(listOf(RESUME.toLong(), 0L), snapshots.first().map { it.completed })
        assertTrue(snapshots.last { it.isNotEmpty() }.all { it.isComplete && !it.retrying })
        assertTrue(snapshots.last().isEmpty())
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
    fun partRedirectedToDifferentFinalUrlReturnsFallback() = runBlocking {
        mode = Mode.REDIRECT_PART
        val target = target()

        assertFalse(download(target))

        assertTrue(requests.any { it.url == RESOLVED_A && it.range == "bytes=0-0" })
        assertTrue(requests.any { it.url == RESOLVED_B && it.range == "bytes=$HALF-${SIZE - 1}" && it.ifRange == ETAG })
        assertFalse(target.exists())
        assertFalse(staging(target).exists())
    }

    @Test
    fun changedFinalUrlDiscardsCheckpointAndDownloadsAllRanges() = runBlocking {
        mode = Mode.REDIRECT
        redirectDestination = RESOLVED_B
        val target = target()
        seedProgress(target, ETAG, RESUME.toLong(), HALF.toLong(), RESOLVED_A)
        RandomAccessFile(File(staging(target), "data.tmp"), "rw").use { data ->
            data.seek(0)
            data.write(ByteArray(RESUME) { 42 })
            data.seek(HALF.toLong())
            data.write(ByteArray(HALF) { 42 })
        }

        assertTrue(download(target))

        assertContentEquals(payload, target.readBytes())
        val finalRanges = requests.filter { it.url == RESOLVED_B }.map { it.range }.toSet()
        assertEquals(setOf("bytes=0-0", "bytes=0-${HALF - 1}", "bytes=$HALF-${SIZE - 1}"), finalRanges)
        assertFalse(staging(target).exists())
    }

    @Test
    fun existingPartsResumeAtTheirOffsetsAndMerge() = runBlocking {
        val target = target()
        seedProgress(target, ETAG, RESUME.toLong(), HALF.toLong())

        assertTrue(download(target))

        assertContentEquals(payload, target.readBytes())
        assertEquals(setOf("bytes=0-0", "bytes=$RESUME-${HALF - 1}"), requests.map { it.range }.toSet())
        assertEquals(2, requests.size)
        assertFalse(staging(target).exists())
    }

    @Test
    fun completedFileSurvivesCrashBeforeStagingCleanup() = runBlocking {
        val target = target()
        seedProgress(target, ETAG, HALF.toLong(), HALF.toLong())
        Files.move(File(staging(target), "data.tmp").toPath(), target.toPath())

        assertTrue(download(target))
        assertContentEquals(payload, target.readBytes())
        assertEquals(listOf("bytes=0-0"), requests.map { it.range })
        assertFalse(staging(target).exists())
    }

    @Test
    fun staleIdentityDiscardsOldPartsBeforeDownloading() = runBlocking {
        val target = target()
        seedProgress(target, "\"old\"", RESUME.toLong(), 0)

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

    @Test
    fun cancellationRetainsCheckpointAndResumesWithoutPublishingPartialData() = runBlocking {
        val target = target()
        try {
            downloader().download(URL, headers(), target, SIZE.toLong(), 2) { throw CancellationException("stop") }
            error("Expected cancellation")
        } catch (_: CancellationException) { }

        assertFalse(target.exists())
        assertEquals(SIZE.toLong(), File(staging(target), "data.tmp").length())
        assertTrue(File(staging(target), "checkpoint").isFile)
        assertFalse(File(staging(target), "0.part").exists())
        requests.clear()
        assertTrue(download(target))
        assertContentEquals(payload, target.readBytes())
        assertTrue(requests.any { it.range != "bytes=0-0" && it.range != "bytes=0-${HALF - 1}" && it.range != "bytes=$HALF-${SIZE - 1}" })
        assertFalse(staging(target).exists())
    }

    @Test
    fun failureRetainsCheckpointForAnotherAttempt() = runBlocking {
        var retried = false
        val target = target()
        try {
            withContext(RangeObserver { ranges -> if (ranges.any { it.retrying }) retried = true }) {
                downloader().download(URL, headers(), target, SIZE.toLong(), 2) { throw IOException("interrupted") }
            }
            error("Expected failure")
        } catch (_: IOException) { }

        assertTrue(retried)
        assertFalse(target.exists())
        assertTrue(File(staging(target), "checkpoint").isFile)
        requests.clear()
        assertTrue(download(target))
        assertContentEquals(payload, target.readBytes())
        assertTrue(requests.any { it.range != "bytes=0-0" && it.range != "bytes=0-${HALF - 1}" && it.range != "bytes=$HALF-${SIZE - 1}" })
    }

    @Test
    fun corruptCheckpointDoesNotTrustPreallocatedLength() = runBlocking {
        val target = target()
        seedProgress(target, ETAG, RESUME.toLong(), 0)
        File(staging(target), "checkpoint").writeText("corrupt")

        assertTrue(download(target))
        assertTrue(requests.any { it.range == "bytes=0-${HALF - 1}" })
        assertTrue(requests.any { it.range == "bytes=$HALF-${SIZE - 1}" })
        assertContentEquals(payload, target.readBytes())
    }

    @Test
    fun bytesBeyondCheckpointAreDownloadedAgain() = runBlocking {
        val target = target()
        seedProgress(target, ETAG, RESUME.toLong(), 0)
        RandomAccessFile(File(staging(target), "data.tmp"), "rw").use {
            it.seek(RESUME.toLong())
            it.write(ByteArray(1024) { 42 })
        }

        assertTrue(download(target))
        assertTrue(requests.any { it.range == "bytes=$RESUME-${HALF - 1}" })
        assertContentEquals(payload, target.readBytes())
    }

    @Test
    fun completedCheckpointReportsRestoredProgress() = runBlocking {
        val target = target()
        seedProgress(target, ETAG, HALF.toLong(), HALF.toLong())
        val progress = mutableListOf<Long>()
        assertTrue(downloader().download(URL, headers(), target, SIZE.toLong(), 2) { progress += it })
        assertEquals(SIZE.toLong(), progress.last())
        assertContentEquals(payload, target.readBytes())
    }

    @Test
    fun probeNetworkFailurePreservesCheckpointForRetry() = runBlocking {
        val target = target()
        seedProgress(target, ETAG, RESUME.toLong(), 0)
        val offline = HttpClient(MockEngine { throw IOException("offline") })
        try {
            try {
                ParallelArtifactDownload(offline).download(URL, headers(), target, SIZE.toLong(), 2) { }
                error("Expected network failure")
            } catch (_: IOException) { }
            assertTrue(File(staging(target), "checkpoint").isFile)
            assertTrue(download(target))
            assertTrue(requests.any { it.range == "bytes=$RESUME-${HALF - 1}" })
            assertContentEquals(payload, target.readBytes())
        } finally { offline.close() }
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

    private fun seedProgress(target: File, etag: String, first: Long, second: Long, resolvedUrl: String = URL) {
        val dir = staging(target).apply { mkdirs() }
        RandomAccessFile(File(dir, "data.tmp"), "rw").use { data ->
            data.setLength(SIZE.toLong())
            data.seek(0)
            data.write(payload, 0, first.toInt())
            data.seek(HALF.toLong())
            data.write(payload, HALF, second.toInt())
        }
        DataOutputStream(File(dir, "checkpoint").outputStream()).use { output ->
            output.writeUTF(rangeIdentity(URL, headers(), SIZE.toLong(), 2, etag, resolvedUrl))
            output.writeInt(2)
            output.writeLong(first)
            output.writeLong(second)
        }
    }

    private data class ObservedRequest(val range: String, val ifRange: String?, val encoding: String?, val token: String?, val url: String)
    private enum class Mode { NORMAL, IGNORE_ALL, IGNORE_PARTS, CHANGED, WEAK, BAD_RANGE, REDIRECT, REDIRECT_PART }

    private companion object {
        const val SIZE = 4 * 1024 * 1024
        const val HALF = SIZE / 2
        const val RESUME = 137 * 1024
        const val URL = "https://example.test/artifact.apk?token=temporary"
        const val RESOLVED_A = "https://example.test/a.apk"
        const val RESOLVED_B = "https://example.test/b.apk"
        const val ETAG = "\"v1\""
    }
}
