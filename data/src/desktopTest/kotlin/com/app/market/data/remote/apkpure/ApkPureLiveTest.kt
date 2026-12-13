package com.app.market.data.remote.apkpure

import com.app.market.data.install.network.assertApkRange
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ApkPureLiveTest {
    @Test
    fun resolvesStandaloneApkFromSearchAndReadsOnlyTheHeader() = runBlocking {
        assumeTrue(System.getenv("APP_MARKET_LIVE_APKPURE") == "1")
        val client = HttpClient(CIO)
        try {
            val api = ApkPureApi(client)
            val hit = api.search("VLC", 0).items.first { it.packageName == "org.videolan.vlc" }
            val app = api.detail(hit.packageName, hit.openLink).app
            val meta = api.downloadMeta(app)
            assertEquals(hit.packageName, meta.packageName)
            assertTrue(meta.versionCode > 0 && meta.size > 0)
            client.assertApkRange(meta)
        } finally { client.close() }
    }
}
