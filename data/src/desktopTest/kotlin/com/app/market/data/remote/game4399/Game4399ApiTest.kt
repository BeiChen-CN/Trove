package com.app.market.data.remote.game4399

import com.app.market.domain.exception.Game4399DownloadUnavailable
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.ScreenshotOrientation
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val GameUrl = "https://sj.yxhapk.com/aes/game"
private const val GameMd5 = "0ff32dd21f5e3477f0434b780b0b7b5f"
private const val RangeTotal = "bytes 0-3/519133607"
private val ZipMagic = byteArrayOf(80, 75, 3, 4)
private val SearchResponse = """{
    "lastId":2, "list":[
        {"id":141546,"title":"原神-官服","size":"495.08M","avatar":"https://fs.img4399.com/ma/icon.jpg",
         "status":"1","support_download":0,"downurl":"http://sj.img4399.com/aes/web","downnum":34012826,"type":"冒险游戏"},
        {"id":"180298","title":"原神测试服","status":"4","status_ext":"3","downurl":"","size":0},
        {"id":0,"title":"无效结果"}
    ]
}"""
private val GameResponse = """{"code":100,"result":{
    "id":"141546","appname":"原神-官服","packag":"com.miHoYo.Yuanshen","status":"1","support_download":"0",
    "size_byte":"519133607","version":"7.2.0","versioncode":"1257","md5_file":"$GameMd5","downurl":"$GameUrl",
    "dev":{"name":"米哈游"},"icopath":"https://fs.img4399.com/ma/icon.jpg","downnum":34012847,"kind_name":"冒险游戏",
    "appinfo":"<b>探索</b>&amp;冒险","applog":"新角色<br />新剧情","dateline":"1793746821",
    "privacy_policy":{"url":"https://ys.mihoyo.com/main/company/privacy"},"beian_number":"沪ICP备19018275号-14A",
    "screens":[{"dimension":"960x1600","url":"https://fs.img4399.com/sj/portrait.jpg"},
               {"dimension":"","url":"https://fs.img4399.com/sj/example_1600x960.jpg"}],
    "videos":[{"url":"http://v.3304399.net/game.mp4?w=1920x1080","img":"https://fs.img4399.com/cover.jpg"}],
    "comment":{"score":"8.1","num":65589,"data":[{"nick":"玩家","content":"喜欢","score":"5"}]},
    "same_manufacturer":[{"id":"312791","appname":"绝区零","packag":"com.HoYoverse.Nap","downurl":""}]
}}"""

class Game4399ApiTest {
    @Test
    fun usesWebsiteCursorAndBlocksReservationWithoutLosingIt() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            assertEquals("/mobile/ajax/search-index.html", request.url.encodedPath)
            assertEquals("原神 & 角色", request.url.parameters["key"])
            when (request.url.parameters["lastId"]) {
                "1" -> respond(SearchResponse)
                "2" -> respond("""{"lastId":-1,"list":[{"id":205277,"title":"原料食材厨神","size":"1.5G"}]}""")
                else -> error("Unexpected page")
            }
        })
        try {
            val api = Game4399Api(client)
            assertTrue(api.search(" ", 0).items.isEmpty())
            val first = api.search(" 原神 & 角色 ", 0)
            assertTrue(first.hasMore)
            assertEquals(listOf(141546L, 180298L), first.items.map { it.appId })
            assertEquals("https://a.4399.cn/mobile/141546.html", first.items.first().openLink)
            assertEquals("", first.items.first().downloadBlockReason)
            assertEquals("website_only", first.items.last().downloadBlockReason)
            val second = api.search("原神 & 角色", 1)
            assertFalse(second.hasMore)
            assertEquals(1610612736L, second.items.single().apkSize)
        } finally { client.close() }
    }

    @Test
    fun searchDownloadResolvesRealPackageAndChecksumsWithoutOpeningDetail() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            when (request.url.host) {
                "a.4399.cn" -> respond(SearchResponse)
                "mapi.yxhapi.com" -> {
                    assertEquals("141546", request.url.parameters["id"])
                    respond(GameResponse)
                }
                else -> {
                    assertEquals(GameUrl, request.url.toString())
                    assertEquals("bytes=0-3", request.headers[HttpHeaders.Range])
                    respond(ZipMagic, HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, RangeTotal))
                }
            }
        })
        try {
            val api = Game4399Api(client)
            val hit = api.search("原神", 0).items.first()
            val meta = api.downloadMeta(hit)
            assertEquals(AppSource.GAME4399, meta.source)
            assertEquals("com.miHoYo.Yuanshen", meta.packageName)
            assertEquals(1257L, meta.versionCode)
            assertEquals("7.2.0", meta.versionName)
            assertEquals(519133607L, meta.size)
            assertEquals(GameUrl, meta.url)
            assertEquals(GameMd5, meta.parts.single().hash)
            assertFailsWith<MarketException> { api.downloadMeta(hit.copy(packageName = "com.other.app")) }
            Unit
        } finally { client.close() }
    }

    @Test
    fun restrictedCdnLeavesDetailAndPreviewsAvailable() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            if (request.url.host == "mapi.yxhapi.com") respond(GameResponse)
            else respond("<html>请到4399游戏盒开始游戏</html>", HttpStatusCode.MethodNotAllowed)
        })
        try {
            val api = Game4399Api(client)
            val detail = api.appDetail(141546, "com.game4399.app141546")
            assertEquals("website_only", detail.app.downloadBlockReason)
            assertEquals("米哈游", detail.app.publisherName)
            assertEquals(4.05, detail.app.ratingScore)
            assertEquals("探索&冒险", detail.introduction)
            assertEquals("新角色\n新剧情", detail.changeLog)
            assertEquals(1793746821000L, detail.updateTime)
            assertEquals(34012847L, detail.downloadCount)
            assertEquals(65589L, detail.commentCount)
            assertEquals("喜欢", detail.comments.single().content)
            assertEquals("com.HoYoverse.Nap", detail.sameDeveloperApps.single().packageName)
            assertEquals(ScreenshotOrientation.PORTRAIT, detail.screenshots[0].orientation)
            assertEquals(ScreenshotOrientation.LANDSCAPE, detail.screenshots[1].orientation)
            assertEquals("https://v.3304399.net/game.mp4?w=1920x1080", detail.videos.single().url)
            assertFailsWith<Game4399DownloadUnavailable> { api.downloadMeta(detail.app) }
            Unit
        } finally { client.close() }
    }

    @Test
    fun refusesErrorPagesIgnoredRangesMismatchedSizesAndNetworkFailures() = runBlocking {
        for (failure in listOf("html", "ignored range", "wrong size", "network")) {
            val client = HttpClient(MockEngine { request ->
                if (request.url.host == "mapi.yxhapi.com") return@MockEngine respond(GameResponse)
                when (failure) {
                    "html" -> respond("<htm", HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, RangeTotal))
                    "ignored range" -> respond(ZipMagic, HttpStatusCode.OK)
                    "wrong size" -> respond(ZipMagic, HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, "bytes 0-3/70677977"))
                    else -> throw IOException("CDN unavailable")
                }
            })
            try {
                val detail = Game4399Api(client).appDetail(141546, "")
                assertEquals("website_only", detail.app.downloadBlockReason)
            } finally { client.close() }
        }
    }

    @Test
    fun boxInstallerOnlyUsedForTheMatchingLauncherRelease() = runBlocking {
        val release = "https://dp.yxhimg.com/dp/9.7/4399Game_9.7.0.49.gongce4399.68bd.apk"
        var advertisedRelease = release
        val client = HttpClient(MockEngine { request ->
            when (request.url.host) {
                "mapi.yxhapi.com" -> respond("""{"code":100,"result":{
                    "id":"33385","appname":"4399游戏盒","packag":"com.m4399.gamecenter","status":"1",
                    "version":"9.7.0.49","versioncode":2404,"size_byte":"70677977","md5_file":"$GameMd5","downurl":"$GameUrl"
                }}""")
                "app.4399.cn" -> respond("""<script>window.JssdkallVariable = { "download_url":"$advertisedRelease?comment=channel" };</script>""")
                else -> {
                    assertEquals(release, request.url.toString())
                    respond(ZipMagic, HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, "bytes 0-3/70677977"))
                }
            }
        })
        try {
            val api = Game4399Api(client)
            val detail = api.appDetail(33385, "")
            val meta = api.downloadMeta(detail.app)
            assertEquals("com.m4399.gamecenter", meta.packageName)
            assertEquals(release, meta.url)
            assertEquals("", meta.parts.single().hash)
            advertisedRelease = release.replace("9.7.0.49", "9.7.0.48")
            assertFailsWith<Game4399DownloadUnavailable> { api.downloadMeta(detail.app) }
            Unit
        } finally { client.close() }
    }

    @Test
    fun malformedAndMismatchedResultsDoNotLookLikeRealGames() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            if (request.url.host == "a.4399.cn") respond("<html>error</html>") else respond(GameResponse)
        })
        try {
            val api = Game4399Api(client)
            assertFailsWith<MarketException> { api.search("原神", 0) }
            assertFailsWith<MarketException> { api.appDetail(33385, "") }
            Unit
        } finally { client.close() }
    }
}
