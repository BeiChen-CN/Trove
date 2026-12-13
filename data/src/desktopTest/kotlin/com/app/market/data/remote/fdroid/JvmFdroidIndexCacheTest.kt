package com.app.market.data.remote.fdroid

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.installed.InstalledPackage
import com.app.market.domain.model.market.AppSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmFdroidIndexCacheTest {
    private val official = FdroidApiConfig().repoBase
    private val tuna = TunaApiConfig.repoBase
    private val nju = FdroidNjuMirrorApiConfig.repoBase
    private val pkg = "org.example.app"
    private val signer = "a".repeat(64)
    private val local = InstalledPackage(pkg, versionCode = 1, versionName = "1", isSystemApp = false, signerSha256 = signer)

    private fun index(code: Int) = """{"packages":{"$pkg":{"versions":{"v":{"file":{"name":"/example.apk"},"manifest":{"versionCode":$code,"signer":{"sha256":["$signer"]}}}}}}}"""

    private fun metadata(index: String, timestamp: Long = 1): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(index.encodeToByteArray()).toHexString()
        return """{"timestamp":$timestamp,"index":{"name":"/index-v2.json","sha256":"$hash","numPackages":1}}"""
    }

    private fun withCache(engine: MockEngine, block: suspend (File, HttpClient) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("fdroid-index-").toFile()
        try {
            HttpClient(engine).use { block(root, it) }
        } finally {
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun stalledOfficialDownloadAcceptsOnlyMatchingMirrorAndKeepsSignerGate() {
        val expected = index(2) + " ".repeat(70_000)
        val compressed = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(expected.encodeToByteArray()) }
        }.toByteArray()
        val engine = MockEngine { request ->
            when (val url = request.url.toString()) {
                "$official/entry.json" -> respond(metadata(expected))
                "$official/index-v2.json" -> throw SocketTimeoutException("No response from official repository")
                "$tuna/index-v2.json" -> respond(index(3))
                "$nju/index-v2.json" -> {
                    assertEquals("gzip", request.headers[HttpHeaders.AcceptEncoding])
                    respond(compressed)
                }
                else -> error("Unexpected request $url")
            }
        }
        withCache(engine) { root, client ->
            val cache = JvmFdroidIndexCache(root, client)
            val api = FdroidApi(client, indexCache = cache)
            val update = api.checkUpdates(listOf(local)).single()
            assertEquals(AppSource.FDROID, update.source)
            assertEquals(2L, update.versionCode)
            assertEquals(2L, cache.fragment(pkg)?.versions?.single()?.versionCode)
            assertTrue(api.checkUpdates(listOf(local.copy(signerSha256 = "b".repeat(64)))).isEmpty())
            assertTrue(api.checkUpdates(listOf(local.copy(signerSha256 = ""))).isEmpty())
        }
    }

    @Test
    fun absentPackageAndProcessRestartReuseFreshMirrorIndex() {
        val engine = MockEngine { request ->
            when (val url = request.url.toString()) {
                "$tuna/entry.json" -> respond(metadata(index(2)))
                "$tuna/index-v2.json" -> respond(index(2))
                else -> error("Unexpected request $url")
            }
        }
        withCache(engine) { root, client ->
            val first = JvmFdroidIndexCache(root, client, TunaApiConfig)
            assertNull(first.fragment("com.other.store"))
            assertNull(first.fragment("com.another.store"))
            val second = JvmFdroidIndexCache(root, client, TunaApiConfig)
            assertEquals(2L, second.summary().apps.getValue(pkg).latest?.versionCode)
            assertEquals(2L, second.fragment(pkg)?.versions?.single()?.versionCode)
            assertEquals(listOf("$tuna/entry.json", "$tuna/index-v2.json"), engine.requestHistory.map { it.url.toString() })
        }
    }

    @Test
    fun explicitMirrorRejectsBadRefreshAndKeepsPreviousVerifiedFragments() {
        var generation = 1L
        val engine = MockEngine { request ->
            when (val url = request.url.toString()) {
                "$nju/entry.json" -> respond(metadata(index(generation.toInt() + 1), generation))
                "$nju/index-v2.json" -> respond(index(if (generation == 1L) 2 else 4))
                else -> error("Unexpected request $url")
            }
        }
        withCache(engine) { root, client ->
            val cache = JvmFdroidIndexCache(root, client, FdroidNjuMirrorApiConfig)
            assertEquals(2L, cache.summary().apps.getValue(pkg).latest?.versionCode)
            generation++
            assertFailsWith<MarketException> { cache.sync() }
            assertEquals(2L, cache.fragment(pkg)?.versions?.single()?.versionCode)
            assertTrue(engine.requestHistory.all { it.url.toString().startsWith("$nju/") })
        }
    }

    @Test
    fun unreachableMetadataNeverAcceptsUnsignedMirrorEntry() {
        val unsigned = ByteArrayOutputStream().apply {
            JarOutputStream(this).use { jar ->
                jar.putNextEntry(JarEntry("entry.json"))
                jar.write(metadata(index(2)).encodeToByteArray())
                jar.closeEntry()
            }
        }.toByteArray()
        val engine = MockEngine { request ->
            when (val url = request.url.toString()) {
                "$official/entry.json" -> respond(metadata(index(2)), HttpStatusCode.ServiceUnavailable)
                "$tuna/entry.jar", "$nju/entry.jar" -> respond(unsigned)
                else -> error("Unexpected request $url")
            }
        }
        withCache(engine) { root, client ->
            assertFailsWith<MarketException> { JvmFdroidIndexCache(root, client).summary() }
            assertEquals(listOf("$official/entry.json", "$tuna/entry.jar", "$nju/entry.jar"),
                engine.requestHistory.map { it.url.toString() })
        }
    }

    @Test
    fun cancellingAnIndexRequestStopsMirrorTraversal() {
        val engine = MockEngine { request ->
            when (val url = request.url.toString()) {
                "$official/entry.json" -> respond(metadata(index(2)))
                "$official/index-v2.json" -> throw CancellationException("Cancelled by user")
                else -> error("Unexpected request $url")
            }
        }
        withCache(engine) { root, client ->
            assertFailsWith<CancellationException> { JvmFdroidIndexCache(root, client).summary() }
        }
    }
}
