package com.app.market.data.install.network

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StagingIdentityTest {
    @Test
    fun resumeRequiresMatchingContentRange() {
        assertTrue(validResumeContentRange("bytes 10-19/20", 10, 20))
        assertFalse(validResumeContentRange("bytes 0-19/20", 10, 20))
        assertFalse(validResumeContentRange("bytes 10-19/30", 10, 20))
        assertFalse(validResumeContentRange(null, 10, 20))
    }

    @Test
    fun changingUrlOrHeadersDiscardsBytesWithoutStoringCredentials() {
        val directory = Files.createTempDirectory("staging-identity").toFile()
        try {
            val target = directory.resolve("package.part")
            val url = "https://github.com/owner/repo/releases/download/v1/app.apk"
            val headers = mapOf("Authorization" to "secret-token")
            assertFalse(prepareStagingIdentity(target, url, headers, 20, ""))
            target.writeBytes(byteArrayOf(1, 2, 3))
            assertTrue(prepareStagingIdentity(target, url, headers, 20, ""))
            assertContentEquals(byteArrayOf(1, 2, 3), target.readBytes())
            assertFalse(directory.resolve("package.part.identity").readText().contains("secret-token"))
            assertFalse(prepareStagingIdentity(target, "https://mirror.example/$url", headers, 20, ""))
            assertFalse(target.exists())
            target.writeBytes(byteArrayOf(4))
            assertFalse(prepareStagingIdentity(target, url, mapOf("Authorization" to "other"), 20, ""))
            assertFalse(target.exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
