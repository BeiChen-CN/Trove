package com.app.market.data.repository

import com.app.market.data.remote.google.GooglePlayFileCredentials
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopGooglePlayTransferTest {
    private val payload = byteArrayOf(0x50, 0x4b, 1, 2, 3)
    private val checksum = MessageDigest.getInstance("SHA-256").digest(payload)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private fun part() = DesktopGooglePlayPart("com.example.app", 1L, 1, "base", payload.size.toLong(), checksum)

    @Test
    fun downloaderMapsLogicalIdentityAndDoesNotForwardOrdinaryHeaders() = runBlocking {
        val root = Files.createTempDirectory("play-transfer")
        val seen = mutableListOf<DesktopGooglePlayPart>()
        val client = HttpClient(MockEngine { request ->
            assertEquals(null, request.headers["Authorization"])
            assertEquals("token=short", request.headers[HttpHeaders.Cookie])
            respond(payload, HttpStatusCode.OK)
        }) { followRedirects = false }
        try {
            val transfer = DesktopGooglePlayTransfer({ part ->
                seen.add(part)
                GooglePlayFileCredentials("https://example.test/file?signature=secret", listOf("token" to "short"))
            }, client)
            val snapshot = com.app.market.data.remote.google.desktopGooglePlaySnapshot()
            val meta = DownloadMeta(
                appId = 1, packageName = "com.example.app", displayName = "Example", versionName = "1",
                versionCode = 1, url = "", size = payload.size.toLong(), source = AppSource.GOOGLE,
                googleOfferType = 1, googleDeviceSnapshot = snapshot, requestHeaders = mapOf("Authorization" to "do-not-send"),
                parts = listOf(DownloadPart("base", "base", "", payload.size.toLong(), checksum, googleSplitId = "")),
            )
            val result = DesktopPackageDownloader(client, root, googlePlayTransfer = transfer).download(meta) { _, _ -> }
            assertEquals(listOf(part().copy(deviceSnapshot = snapshot)), seen)
            assertContentEquals(payload, Files.readAllBytes(result.resolve(desktopDownloadFileNames(meta).single())))
        } finally {
            client.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun expiredCredentialsAreRefreshedWithoutPersistingThem() = runBlocking {
        val root = Files.createTempDirectory("play-transfer")
        val target = root.resolve("base.part")
        var calls = 0
        val client = HttpClient(MockEngine { request ->
            assertEquals("secret=$calls", request.headers[HttpHeaders.Cookie])
            if (calls == 1) respond("", HttpStatusCode.Forbidden)
            else respond(payload, HttpStatusCode.OK)
        }) { followRedirects = false }
        try {
            val transfer = DesktopGooglePlayTransfer({
                calls++
                GooglePlayFileCredentials("https://example.test/file?secret=$calls", listOf("secret" to "$calls"))
            }, client)
            transfer.stage(part(), target) { }
            assertEquals(2, calls)
            assertContentEquals(payload, Files.readAllBytes(target))
            assertEquals(listOf("base.part"), Files.list(root).use { paths -> paths.map { it.fileName.toString() }.toList() })
        } finally {
            client.close()
            Files.deleteIfExists(target)
            Files.deleteIfExists(root)
        }
    }

    @Test
    fun redirectLimitAndBadDigestLeaveNoFile() = runBlocking {
        val root = Files.createTempDirectory("play-transfer")
        val target = root.resolve("base.part")
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.test/file"))
        })
        try {
            val transfer = DesktopGooglePlayTransfer({ GooglePlayFileCredentials("https://example.test/file", listOf("token" to "secret")) }, client)
            Files.write(target, payload)
            assertFailsWith<IllegalStateException> { transfer.stage(part(), target) { } }
            assertEquals(6, requests)
            assertFalse(Files.exists(target))
            assertFailsWith<IllegalStateException> { transfer.stage(part().copy(checksum = "bad"), target) { } }
            assertEquals(6, requests)
        } finally {
            client.close()
            Files.deleteIfExists(target)
            Files.deleteIfExists(root)
        }
    }

    @Test
    fun redirectsRespectOriginalOriginAndAllowFiveHops() = runBlocking {
        val root = Files.createTempDirectory("play-transfer")
        val target = root.resolve("base.part")
        val seen = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            val url = request.url.toString()
            seen.add(url)
            val sameOrigin = request.url.host == "example.test" && request.url.port == 443
            assertEquals(if (sameOrigin) "token=secret" else null, request.headers[HttpHeaders.Cookie])
            assertEquals("identity", request.headers[HttpHeaders.AcceptEncoding])
            when (seen.size) {
                1 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/same"))
                2 -> respond("", HttpStatusCode.MovedPermanently, headersOf(HttpHeaders.Location, "https://other.test/file"))
                3 -> respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://example.test:444/file"))
                4 -> respond("", HttpStatusCode.PermanentRedirect, headersOf(HttpHeaders.Location, "https://example.test/back"))
                5 -> respond("", HttpStatusCode.SeeOther, headersOf(HttpHeaders.Location, "final"))
                else -> respond(payload, HttpStatusCode.OK)
            }
        })
        try {
            val transfer = DesktopGooglePlayTransfer({ GooglePlayFileCredentials("https://example.test/start", listOf("token" to "secret")) }, client)
            transfer.stage(part(), target) { }
            assertEquals(6, seen.size)
            assertEquals("https://example.test/final", seen.last())
            assertContentEquals(payload, Files.readAllBytes(target))
        } finally {
            client.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun rejectsInsecureAndMalformedRedirectsWithoutFollowingThem() = runBlocking {
        for (location in listOf("http://example.test/file", "https://user@example.test/file", "http://[invalid")) {
            val root = Files.createTempDirectory("play-transfer")
            val target = root.resolve("base.part")
            var requests = 0
            val client = HttpClient(MockEngine {
                requests++
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, location))
            })
            try {
                val transfer = DesktopGooglePlayTransfer({ GooglePlayFileCredentials("https://example.test/file", listOf("token" to "secret")) }, client)
                assertFailsWith<IllegalStateException> { transfer.stage(part(), target) { } }
                assertEquals(1, requests)
                assertFalse(Files.exists(target))
            } finally {
                client.close()
                root.toFile().deleteRecursively()
            }
        }
    }

    @Test
    fun redirectWithoutLocationIsRejected() = runBlocking {
        val root = Files.createTempDirectory("play-transfer")
        val target = root.resolve("base.part")
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respond("", HttpStatusCode.Found)
        })
        try {
            val transfer = DesktopGooglePlayTransfer({ GooglePlayFileCredentials("https://example.test/file", emptyList()) }, client)
            assertFailsWith<IllegalStateException> { transfer.stage(part(), target) { } }
            assertEquals(1, requests)
            assertFalse(Files.exists(target))
        } finally {
            client.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun expiredRedirectTargetRefreshesOriginalCredentials() = runBlocking {
        val root = Files.createTempDirectory("play-transfer")
        val target = root.resolve("base.part")
        var calls = 0
        var requests = 0
        val client = HttpClient(MockEngine { request ->
            requests++
            if (request.url.host == "example.test") {
                assertEquals("secret=$calls", request.headers[HttpHeaders.Cookie])
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.test/file"))
            } else {
                assertEquals(null, request.headers[HttpHeaders.Cookie])
                if (calls == 1) respond("", HttpStatusCode.Forbidden) else respond(payload, HttpStatusCode.OK)
            }
        }) { followRedirects = false }
        try {
            val transfer = DesktopGooglePlayTransfer({
                calls++
                GooglePlayFileCredentials("https://example.test/file", listOf("secret" to "$calls"))
            }, client)
            transfer.stage(part(), target) { }
            assertEquals(2, calls)
            assertEquals(4, requests)
            assertContentEquals(payload, Files.readAllBytes(target))
        } finally {
            client.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun wrongChecksumAndSizeDiscardDownloadedBytes() = runBlocking {
        val root = Files.createTempDirectory("play-transfer")
        val target = root.resolve("base.part")
        val client = HttpClient(MockEngine { respond(payload, HttpStatusCode.OK) }) { followRedirects = false }
        try {
            val transfer = DesktopGooglePlayTransfer({ GooglePlayFileCredentials("https://example.test/file", emptyList()) }, client)
            assertFailsWith<IllegalStateException> { transfer.stage(part().copy(checksum = "0".repeat(64)), target) { } }
            assertFalse(Files.exists(target))
            assertFailsWith<IllegalStateException> { transfer.stage(part().copy(size = payload.size.toLong() + 1), target) { } }
            assertFalse(Files.exists(target))
        } finally {
            client.close()
            Files.deleteIfExists(target)
            Files.deleteIfExists(root)
        }
    }

    @Test
    fun rejectsHttpAndCancellationCleansPartialFile() = runBlocking {
        val root = Files.createTempDirectory("play-transfer")
        val target = root.resolve("base.part")
        val client = HttpClient(MockEngine { respond(payload, HttpStatusCode.OK) }) { followRedirects = false }
        try {
            val insecure = DesktopGooglePlayTransfer({ GooglePlayFileCredentials("http://example.test/file", emptyList()) }, client)
            assertFailsWith<IllegalStateException> { insecure.stage(part(), target) { } }
            val transfer = DesktopGooglePlayTransfer({ GooglePlayFileCredentials("https://example.test/file", emptyList()) }, client)
            assertFailsWith<CancellationException> { transfer.stage(part(), target) { if (it > 0) throw CancellationException("cancel") } }
            assertFalse(Files.exists(target))
            assertTrue(Files.list(root).use { !it.findAny().isPresent })
        } finally {
            client.close()
            Files.deleteIfExists(target)
            Files.deleteIfExists(root)
        }
    }
}
