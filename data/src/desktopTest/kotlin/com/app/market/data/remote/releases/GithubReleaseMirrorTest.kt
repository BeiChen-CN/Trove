package com.app.market.data.remote.releases

import com.app.market.domain.repository.isValidGithubReleaseMirror
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GithubReleaseMirrorTest {
    @Test
    fun mapsOnlyExactPublicReleaseAssetUrls() {
        val url = "https://github.com/owner/project/releases/download/v1.0/app.apk"
        assertEquals(url, mapGithubReleaseAsset(url, ""))
        assertEquals("https://mirror.example/base/$url", mapGithubReleaseAsset(url, "https://mirror.example/base/"))
        for (other in listOf(
            "http://github.com/owner/project/releases/download/v1/app.apk",
            "https://github.com.evil.test/owner/project/releases/download/v1/app.apk",
            "https://user:secret@github.com/owner/project/releases/download/v1/app.apk",
            "https://github.com/owner/project/releases/download/v1/app.apk?token=secret",
            "https://github.com/owner/project/releases/download/v1/app.apk#secret",
            "https://github.com/owner/project/releases/tag/v1",
            "https://github.com/owner/project/releases/download/v1",
            "https://gitlab.com/owner/project/releases/download/v1/app.apk",
        )) assertEquals(other, mapGithubReleaseAsset(other, "https://mirror.example"))
        assertEquals(url, mapGithubReleaseAsset(url, "https://user:secret@mirror.example"))
    }

    @Test
    fun validatesMirrorPrefixes() {
        listOf("", "https://mirror.example", "https://mirror.example:8443/base/path/").forEach { assertTrue(isValidGithubReleaseMirror(it), it) }
        listOf("http://mirror.example", "https://user@mirror.example", "https://mirror.example/?token=x", "https://mirror.example/#x", "https://mirror.example/../x", "https://mirror.example:65536", "https://mirror.example.evil@github.com").forEach { assertFalse(isValidGithubReleaseMirror(it), it) }
    }
}
