package com.app.market.data.download

import com.app.market.domain.model.install.InstallArtifact
import com.app.market.domain.model.install.InstallRequest
import com.app.market.domain.model.install.InstallSource
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.SourceProxySettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SystemDownloadPolicyTest {
    private val remote = InstallSource.Remote("https://cdn.example/app.apk", mapOf("User-Agent" to "Trove"))
    private val artifact = InstallArtifact("base.apk", remote)
    private val request = InstallRequest("id", "org.example", "Example", "1", 1, listOf(artifact), marketSource = AppSource.FDROID)
    private val settings = SourceProxySettings(enabled = true, sources = setOf(AppSource.GITHUB))

    @Test
    fun leavesProxiedAndSpecialTransfersInProcess() {
        assertEquals(remote, request.systemDownloadSource(settings))
        for (source in listOf(AppSource.GITHUB, AppSource.APPCHINA, AppSource.GOOGLE)) {
            assertNull(request.copy(marketSource = source).systemDownloadSource(settings))
        }
        assertNull(request.copy(artifacts = listOf(artifact, artifact.copy(name = "extra.apk"))).systemDownloadSource(settings))
        for (source in listOf(remote.copy(url = "http://example.test/app"), InstallSource.Local("content://apk"),
            remote.copy(headers = mapOf("cookie" to "private")), remote.copy(headers = mapOf("AUTHORIZATION" to "private")),
            InstallSource.Delta(remote, remote, 1, patchVersion = 1, baseApkPath = "base.apk"))) {
            assertNull(request.copy(artifacts = listOf(artifact.copy(source = source))).systemDownloadSource(settings))
        }
    }
}
