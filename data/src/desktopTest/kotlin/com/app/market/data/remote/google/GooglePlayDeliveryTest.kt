package com.app.market.data.remote.google

import com.aurora.gplayapi.model.AppFile
import com.aurora.gplayapi.model.Delivery
import com.aurora.gplayapi.model.DeliveryEncryption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GooglePlayDeliveryTest {
    @Test
    fun registrySnapshotRoundTripsAllPropertiesAndDropsUnknownKeys() {
        val original = requireNotNull(com.aurora.gplayapi.device.DeviceRegistry.byId("px_9a"))
        val values = original.toProperties().apply {
            setProperty("token", "secret")
            setProperty("cookie", "secret")
            setProperty("url", "https://example.test/secret")
        }
        val snapshot = googlePlaySnapshot(values, java.util.Locale.US)
        assertEquals(original.properties, snapshot.properties)
        assertEquals(original.properties, snapshot.toDeviceProfile().properties)
        assertEquals("en-US", snapshot.locale)
        assertFailsWith<IllegalArgumentException> {
            snapshot.copy(properties = snapshot.properties + ("token" to "secret"))
        }
        assertFailsWith<IllegalArgumentException> {
            snapshot.copy(properties = snapshot.properties - "Build.MODEL").toDeviceProfile()
        }
    }

    private val sha256 = "ab".repeat(32)
    private val sha1 = "cd".repeat(20)
    private val md5 = "ef".repeat(16)
    private val file = GooglePlayFile("split:config.en", 123L, sha256, sha1, md5)

    private fun verify(
        files: List<GooglePlayFile> = listOf(file),
        version: Long = 42,
        actualVersion: Long = 42,
        splitId: String = file.splitId,
        size: Long = 123,
        checksum: String = sha256,
    ) = verifiedGooglePlayFileIndex(files, version, actualVersion, splitId, size, checksum)

    @Test
    fun acceptsEachSupportedDigestIgnoringHexCase() {
        for (checksum in listOf(sha256, sha1, md5)) {
            assertEquals(0, verify(checksum = checksum.uppercase()))
        }
    }

    @Test
    fun rejectsMissingMalformedOrMismatchedDigest() {
        for (checksum in listOf("", "0".repeat(63), "g".repeat(64), "a".repeat(64), " $sha256")) {
            assertFailsWith<IllegalArgumentException> { verify(checksum = checksum) }
        }
        assertFailsWith<IllegalArgumentException> { verify(files = listOf(file.copy(sha256 = null))) }
        assertFailsWith<IllegalArgumentException> { verify(files = listOf(file.copy(sha1 = null)), checksum = sha1) }
        assertFailsWith<IllegalArgumentException> { verify(files = listOf(file.copy(md5 = null)), checksum = md5) }
    }

    @Test
    fun splitDeliveryWithoutServedVersionKeepsTheRequestedVersion() {
        val snapshot = desktopGooglePlaySnapshot()
        val base = AppFile(name = "base.apk", size = 200, sha256 = sha256)
        val split = AppFile(name = "config.en.apk", type = AppFile.Type.SPLIT, size = 123, sha1 = sha1)
        val delivery = Delivery(files = listOf(base, split))
        fun release(response: Delivery) = response.toGooglePlayRelease("com.example.app", 42, 1, snapshot)

        val result = release(delivery)
        assertEquals(42L, result.versionCode)
        assertEquals(listOf("base", "split:config.en"), result.files.map { it.splitId })
        assertEquals(result, release(delivery.copy(versionCode = 42)))
        assertFailsWith<IllegalArgumentException> { release(delivery.copy(versionCode = 43)) }
        assertFailsWith<IllegalArgumentException> { release(delivery.copy(encryption = DeliveryEncryption())) }
        assertFailsWith<IllegalArgumentException> { release(delivery.copy(files = listOf(split))) }
    }

    @Test
    fun omittedServedVersionStillRequiresThePinnedFileIdentity() {
        assertEquals(0, verify(actualVersion = 0))
        assertFailsWith<IllegalArgumentException> { verify(actualVersion = 0, checksum = "0".repeat(64)) }
        assertFailsWith<IllegalArgumentException> { verify(actualVersion = 0, size = 124) }
        assertFailsWith<IllegalArgumentException> { verify(actualVersion = 0, splitId = "base") }
    }

    @Test
    fun rejectsChangedVersionInvalidRequestSizeAndId() {
        assertFailsWith<IllegalArgumentException> { verify(actualVersion = -1) }
        assertFailsWith<IllegalArgumentException> { verify(actualVersion = 43) }
        assertFailsWith<IllegalArgumentException> { verify(version = 0, actualVersion = 0) }
        assertFailsWith<IllegalArgumentException> { verify(size = 0) }
        assertFailsWith<IllegalArgumentException> { verify(size = 124) }
        assertFailsWith<IllegalArgumentException> { verify(files = listOf(file.copy(size = null))) }
        assertFailsWith<IllegalArgumentException> { verify(splitId = "base") }
    }

    @Test
    fun emptyTaskSplitIdResolvesTheBaseFile() {
        val base = GooglePlayFile("base", 10, sha256, null, null)
        assertEquals(0, verify(files = listOf(base), splitId = "", size = 10))
    }

    @Test
    fun rejectsDuplicateIdsEvenWhenAnotherFileIsRequested() {
        val base = GooglePlayFile("base", 10, sha256, null, null)
        assertFailsWith<IllegalArgumentException> { verify(files = listOf(base, file, file), splitId = "base", size = 10) }
        assertFailsWith<IllegalArgumentException> { verify(files = listOf(file, file)) }
    }

    @Test
    fun credentialsStringDoesNotExposeSecrets() {
        assertEquals("GooglePlayFileCredentials(redacted)", GooglePlayFileCredentials("https://secret", listOf("token" to "secret")).toString())
    }
}
