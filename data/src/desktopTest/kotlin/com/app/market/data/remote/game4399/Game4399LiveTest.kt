package com.app.market.data.remote.game4399

import com.app.market.domain.model.market.AppSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Game4399LiveTest {
    @Test
    fun resolvesGameAndPublicBoxApk() = runBlocking {
        assumeTrue(System.getenv("APP_MARKET_LIVE_4399") == "1")
        val client = HttpClient(CIO)
        try {
            val api = Game4399Api(client)
            val hit = api.search("原神", 0).items.first { it.appId == 141546L }
            val detail = api.appDetail(hit.appId, hit.packageName)
            assertEquals("com.miHoYo.Yuanshen", detail.app.packageName)
            assertTrue(detail.app.versionCode > 0L)
            assertTrue(detail.screenshots.isNotEmpty())
            val box = api.search("4399游戏盒", 0).items.first { it.appId == 33385L }
            val meta = api.downloadMeta(box)
            assertEquals(AppSource.GAME4399, meta.source)
            assertEquals("com.m4399.gamecenter", meta.packageName)
            assertTrue(meta.url.startsWith("https://dp.yxhimg.com/"))
            assertTrue(meta.size > 0L)
        } finally { client.close() }
    }
}
