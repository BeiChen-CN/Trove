package com.app.market.data.repository

import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.install.InstallSource
import com.app.market.domain.model.market.AppSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GooglePlayDownloadMappingTest {
    private val meta = DownloadMeta(
        appId = 1L,
        packageName = "example.app",
        displayName = "Example",
        versionName = "1",
        versionCode = 4_294_967_297L,
        url = "https://temporary.example/base?secret=token",
        size = 30L,
        requestHeaders = mapOf("Cookie" to "secret"),
        source = AppSource.GOOGLE,
        googleOfferType = 1,
        googleDeviceSnapshot = com.app.market.data.remote.google.desktopGooglePlaySnapshot(),
        parts = listOf(
            DownloadPart("base", "base", "https://temporary.example/base", 10L, "hash-base", googleSplitId = ""),
            DownloadPart("arm64", "split", "https://temporary.example/split", 20L, "hash-split", googleSplitId = "split:config.arm64_v8a"),
        ),
    )

    private fun map(meta: DownloadMeta) = meta.googlePlayArtifacts { index, _, _ -> "$index.apk" }

    @Test
    fun mapsLogicalSourcesAndPreservesIntegrityMetadata() {
        val artifacts = map(meta)
        assertEquals(InstallSource.GooglePlay("example.app", 4_294_967_297L, 1, "", meta.googleDeviceSnapshot), artifacts[0].source)
        assertEquals(InstallSource.GooglePlay("example.app", 4_294_967_297L, 1, "split:config.arm64_v8a", meta.googleDeviceSnapshot), artifacts[1].source)
        assertEquals(listOf(10L, 20L), artifacts.map { it.size })
        assertEquals(listOf("hash-base", "hash-split"), artifacts.map { it.checksum })
    }

    @Test
    fun missingIdentityFailsWithoutFallingBackToUrl() {
        val invalid = listOf(
            meta.copy(packageName = " "),
            meta.copy(versionCode = 0L),
            meta.copy(googleOfferType = null),
            meta.copy(parts = emptyList()),
            meta.copy(parts = listOf(meta.parts[0].copy(googleSplitId = null))),
            meta.copy(parts = listOf(meta.parts[0].copy(googleSplitId = " "))),
            meta.copy(parts = listOf(meta.parts[0], meta.parts[1].copy(googleSplitId = null))),
        )
        invalid.forEach { assertFailsWith<IllegalArgumentException> { map(it) } }
    }
}
