package com.app.market.data.remote.huluxia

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

class HuluxiaApiTest {
    @Test
    fun selectsUnobfuscatedApkSwapsTencentCdnAndUpgradesIconHttps() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            assertEquals("search.huluxia.com", request.url.host)
            assertEquals("0", request.url.parameters["start"])
            assertEquals("20", request.url.parameters["count"])
            respond(
                """{"gameapps":[
                    {
                        "appid":101,"apptitle":"Test App","packname":"com.example.one","appversion":"1.2.3",
                        "versionCode":123,"applogo":"http://cdn.u1.huluxia.com/logo.png","pageSize":1024,
                        "shortdesc":"desc","localurl":{"url":"http://cdn.tencent.huluxia.com/game/a.apk?t=1"},
                        "cdnUrls3":{"0":"http://cdn.junshu.huluxia.com/game/a.rpk"}
                    },
                    {
                        "appid":102,"apptitle":"Mirror Fallback","packname":"com.example.two",
                        "localurl":{"url":"http://cdn.junshu.huluxia.com/game/b.rpk"},
                        "cdnUrls3":{"0":0,"1":{"nested":true},"2":"http://cdn.tencent.huluxia.com/game/b.apk","3":"http://cdn.junshu.huluxia.com/game/b.apk"}
                    },
                    {
                        "appid":103,"apptitle":"Zip Only","packname":"com.example.zip",
                        "localurl":{"url":"http://cdn.tencent.huluxia.com/game/c.zip"},
                        "cdnUrls3":{"0":"http://cdn.junshu.huluxia.com/game/c.zip","1":"http://cdn.junshu.huluxia.com/game/c.rpk"}
                    }
                ]}""",
            )
        })
        try {
            val api = HuluxiaApi(client)
            assertTrue(api.search("  ", 0).items.isEmpty())
            val page = api.search("test", -2)
            assertFalse(page.hasMore)
            assertEquals(3, page.items.size)
            assertEquals("https://cdn.u1.huluxia.com/logo.png", page.items[0].icon)

            val meta1 = api.downloadMeta(page.items[0])
            assertEquals(AppSource.HULUXIA, meta1.source)
            assertEquals("http://cdn.junshu.huluxia.com/game/a.apk?t=1", meta1.url)

            val meta2 = api.downloadMeta(page.items[1])
            assertEquals("http://cdn.junshu.huluxia.com/game/b.apk", meta2.url)

            assertFailsWith<MarketException> { api.downloadMeta(page.items[2]) }
            Unit
        } finally { client.close() }
    }

    @Test
    fun resolvesColdCacheViaPackageNameAndRejectsErrors() = runBlocking {
        var fail = false
        val client = HttpClient(MockEngine { request ->
            if (fail) return@MockEngine respond("error", HttpStatusCode.InternalServerError)
            assertEquals("com.example.cold", request.url.parameters["keyword"])
            respond(
                """{"gameapps":[{"appid":201,"apptitle":"Cold","packname":"com.example.cold",
                    "localurl":{"url":"http://cdn.junshu.huluxia.com/game/cold.apk"}}]}""",
            )
        })
        try {
            val api = HuluxiaApi(client)
            val detail = api.detail(201, "com.example.cold")
            assertEquals("Cold", detail.app.displayName)
            assertEquals("http://cdn.junshu.huluxia.com/game/cold.apk", api.downloadMeta(detail.app).url)

            fail = true
            assertFailsWith<MarketException> { api.search("test", 0) }
            Unit
        } finally { client.close() }
    }

    @Test
    fun rejectsMalformedJsonAndEvictsOldCacheEntriesSafely() = runBlocking {
        var body = """{"gameapps":"not-an-array"}"""
        val client = HttpClient(MockEngine { respond(body) })
        try {
            val api = HuluxiaApi(client)
            assertFailsWith<MarketException> { api.search("bad", 0) }

            val many = (1..270).joinToString(",") {
                """{"appid":$it,"apptitle":"App $it","packname":"com.example.a$it","localurl":{"url":"http://cdn.junshu.huluxia.com/$it.apk"}}"""
            }
            body = """{"gameapps":[$many]}"""
            val page = api.search("many", 0)
            assertTrue(page.hasMore)
            assertEquals(270, page.items.size)
            // 最新条目仍在缓存中
            assertEquals("http://cdn.junshu.huluxia.com/270.apk", api.downloadMeta(page.items.last()).url)
            Unit
        } finally { client.close() }
    }
}
