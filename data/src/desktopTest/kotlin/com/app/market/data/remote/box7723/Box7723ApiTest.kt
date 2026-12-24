package com.app.market.data.remote.box7723

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Box7723ApiTest {
    @Test
    fun searchFiltersUpResourcesAndParsesEntries() = runBlocking {
        val client = HttpClient(MockEngine {
            respond(
                """{"data":[
                    {"id":101,"title":"Demo &amp; Game","detail_url":"/apps/101","icon":"https://img.7723.cn/101.png","intro":"<b>Fun</b> game","size":"12.5 MB"},
                    {"id":202,"title":"UP Mod","detail_url":"/ups/202","icon":"https://img.7723.cn/202.png","intro":"up","size":"5 MB"}
                ]}""",
            )
        })
        try {
            val api = Box7723Api(client)
            val page = api.search("demo", 0)
            assertFalse(page.hasMore)
            assertEquals(1, page.items.size)
            val item = page.items.single()
            assertEquals(101L, item.appId)
            assertEquals("Demo & Game", item.displayName)
            assertEquals("Fun game", item.changeLog)
            assertEquals("com.box7723.app101", item.packageName)
            assertEquals((12.5 * 1024 * 1024).toLong(), item.apkSize)
            assertEquals(AppSource.BOX7723, item.source)
        } finally {
            client.close()
        }
    }

    @Test
    fun detailParsesPackageVersionAndScreenshots() = runBlocking {
        val client = HttpClient(MockEngine {
            respond(
                """
                <html><body>
                <h1 class="words">Demo &amp; Game</h1>
                <img class="m-img" src="https://img.7723.cn/icon.png" />
                <p class="item-l">APK包名</p><p class="item-r">com.demo.game</p>
                <p class="item-l">游戏版本</p><p class="item-r">2.3.1</p>
                <p class="item-l">游戏大小</p><p class="item-r">20 MB</p>
                <p class="item-l">供应商</p><p class="item-r">Demo Studio</p>
                <p class="item-l">分类</p><p class="item-r">Action</p>
                <p class="detail-phrase__des">Editor pick</p>
                <div class="detail-desc__info"><p>Full desc</p></div>
                <img class="img" src="https://img.7723.cn/attachments/jietu/1.jpg?w=400" />
                </body></html>
                """.trimIndent(),
            )
        })
        try {
            val api = Box7723Api(client)
            val detail = api.appDetail(101L)
            assertEquals("com.demo.game", detail.app.packageName)
            assertEquals("2.3.1", detail.app.versionName)
            assertEquals("Demo Studio", detail.app.publisherName)
            assertEquals("Action", detail.category)
            assertEquals("Editor pick", detail.brief)
            assertEquals("Full desc", detail.introduction)
            assertEquals(1, detail.screenshots.size)
            assertEquals("https://img.7723.cn/attachments/jietu/1.jpg", detail.screenshots.single().expandedUrl)
        } finally {
            client.close()
        }
    }

    @Test
    fun downloadMetaAndErrorPropagation() = runBlocking {
        var mode = "ok"
        val client = HttpClient(MockEngine {
            when (mode) {
                "ok" -> respond("""{"downsurl":"https://dl.7723.cn/demo.apk"}""")
                "empty" -> respond("""{"downsurl":""}""")
                else -> respond("error", HttpStatusCode.BadGateway)
            }
        })
        try {
            val api = Box7723Api(client)
            val app = api.search("demo", 0).items.firstOrNull()
            // Directly invoke downloadMeta with a stubbed MarketAppInfo
            val stub = com.app.market.domain.model.market.MarketAppInfo(
                appId = 101L,
                packageName = "com.demo.game",
                displayName = "Demo",
                publisherName = "",
                versionName = "1.0",
                versionCode = 1L,
                icon = "",
                apkSize = 100L,
                ratingScore = 0.0,
                source = AppSource.BOX7723,
            )
            assertTrue(app == null)
            val meta = api.downloadMeta(stub)
            assertEquals("https://dl.7723.cn/demo.apk", meta.url)
            assertEquals(AppSource.BOX7723, meta.source)

            mode = "empty"
            assertFailsWith<MarketException> { api.downloadMeta(stub) }
            mode = "http"
            assertFailsWith<MarketException> { api.search("demo", 0) }
            Unit
        } finally {
            client.close()
        }
    }
}
