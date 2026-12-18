package com.app.market.data.remote.huluxia

import com.app.market.domain.model.market.AppSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Explicit opt-in live smoke for the public Huluxia search API. */
class HuluxiaLiveTest {
    @Test
    fun resolvesSearchDetailAndDownload() = runBlocking {
        assumeTrue(System.getenv("APP_MARKET_LIVE_HULUXIA") == "1")
        val client = HttpClient(CIO)
        try {
            val api = HuluxiaApi(client)
            val page = api.search("地铁跑酷", 0)
            assertTrue(page.items.isNotEmpty())
            val hit = page.items.first { it.packageName.isNotBlank() }
            assertEquals(AppSource.HULUXIA, hit.source)
            val detail = api.detail(hit.appId, hit.packageName)
            assertEquals(AppSource.HULUXIA, detail.app.source)
            val meta = api.downloadMeta(detail.app)
            assertTrue(meta.url.substringBefore('?').endsWith(".apk", ignoreCase = true))
            assertEquals(AppSource.HULUXIA, meta.source)
        } finally {
            client.close()
        }
    }
}
