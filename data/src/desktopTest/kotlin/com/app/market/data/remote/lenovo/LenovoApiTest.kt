package com.app.market.data.remote.lenovo

import com.app.market.data.platform.installSharedHttp
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.installed.InstalledPackage
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateStatus
import com.app.market.domain.repository.InstalledPackagesRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class LenovoApiTest {
    private val installed = InstalledPackagesRepository {
        listOf(
            InstalledPackage("com.demo", versionCode = 1L, isSystemApp = false, versionName = "1.0"),
            InstalledPackage("com.missing", versionCode = 1L, isSystemApp = false),
        )
    }

    @Test
    fun filtersAdsAndFillerRanksAndDownloads() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.contains("/redsea/api/")) {
                respond(
                    """{"result":{"docs":[
                        {"appid":1,"appname":"Demo","apppack":"com.demo","appversion":"2.0","appversioncode":"20","db_apksize":"12345","iconaddr":"http://img.lenovomm.com/icon.png","star":4.5,"downCount":"3亿次安装"},
                        {"appid":2,"appname":"Demo Ad","apppack":"com.ad","advertCode":"ad-1","appversioncode":"9"},
                        {"appid":5,"appname":"Demo BoolFalse","apppack":"com.boolfalse","advertCode":false,"appversioncode":"9"},
                        {"appid":6,"appname":"Demo StrFalse","apppack":"com.strfalse","advertCode":"false","appversioncode":"9"},
                        {"appid":7,"appname":"Demo Zero","apppack":"com.zero","advertCode":0,"appversioncode":"9"},
                        {"appid":8,"appname":"Demo BoolTrue","apppack":"com.booltrue","advertCode":true,"appversioncode":"9"},
                        {"appid":9,"appname":"Demo NumAd","apppack":"com.numad","advertCode":2,"appversioncode":"9"},
                        {"appid":3,"appname":"Unrelated","apppack":"com.other","appversioncode":"9"},
                        {"appid":4,"appname":"Demo","apppack":"com.demo","appversioncode":"19"}
                    ]}}""",
                )
            } else {
                respond(detailHtml)
            }
        })
        try {
            val api = LenovoApi(client, installed)
            val page = api.search("demo", 0)
            assertFalse(page.hasMore)
            assertEquals(listOf(1L, 5L, 6L, 7L), page.items.map { it.appId })
            val primary = page.items.first()
            assertEquals(20L, primary.versionCode)
            assertEquals(12345L, primary.apkSize)
            assertEquals("https://img.lenovomm.com/icon.png", primary.icon)
            assertEquals(300_000_000L, primary.downloadCount)
            assertEquals(emptyList(), api.search("demo", 1).items)

            val meta = api.downloadMeta(primary)
            assertEquals(AppSource.LENOVO, meta.source)
            assertEquals("https://3g.lenovomm.com/w3g/yydownload/com.demo/17071", meta.url)
        } finally { client.close() }
    }

    @Test
    fun detailPageDrivesUpdatesAndMissingPackage() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("com.demo")) {
                respond(detailHtml)
            } else {
                respond("missing", HttpStatusCode.InternalServerError)
            }
        })
        try {
            val api = LenovoApi(client, installed)
            val updates = api.checkUpdates()
            assertEquals(listOf("com.demo"), updates.map { it.packageName })
            assertEquals(20L, updates.single().versionCode)
            assertEquals("2.0", updates.single().versionName)
            assertEquals(1L, updates.single().installedVersionCode)

            val manual = api.checkManualUpdate(ManualUpdateRequest("com.demo", versionCode = 20L))
            assertEquals(ManualUpdateStatus.RECOGNIZED_NO_UPDATE, manual.status)
            val missing = api.checkManualUpdate(ManualUpdateRequest("com.missing", versionCode = 1L))
            assertEquals(ManualUpdateStatus.NOT_FOUND, missing.status)
        } finally { client.close() }
    }

    @Test
    fun missingPackage500IsNotRetriedBySharedHttpPlugin() = runBlocking {
        var attempts = 0
        val client = HttpClient(MockEngine {
            attempts++
            respond("", HttpStatusCode.InternalServerError)
        }) {
            installSharedHttp()
        }
        try {
            val api = LenovoApi(client, installed)
            val result = api.checkManualUpdate(ManualUpdateRequest("com.missing", versionCode = 1L))
            assertEquals(ManualUpdateStatus.NOT_FOUND, result.status)
            assertEquals(1, attempts)
        } finally { client.close() }
    }

    @Test
    fun decodesHtmlEntitiesInDetailVersionName() = runBlocking {
        val client = HttpClient(MockEngine {
            respond(
                """
                <html><body>
                <a data-url="https://3g.lenovomm.com/w3g/yydownload/com.demo/17071?dlvc=20&amp;dlname=Demo&amp;dlsize=12345&amp;dlicon=https://img.lenovomm.com/icon.png"></a>
                <div><span class="label">当前版本：</span> <span class="text"> 2.0&amp;beta&#48; </span></div>
                </body></html>
                """.trimIndent(),
            )
        })
        try {
            val api = LenovoApi(client, installed)
            val detail = api.detail(0L, "com.demo")
            assertEquals("2.0&beta0", detail.app.versionName)
        } finally { client.close() }
    }

    @Test
    fun propagatesHttpAndParseErrors() = runBlocking {
        var mode = "http"
        val client = HttpClient(MockEngine {
            if (mode == "http") respond("fail", HttpStatusCode.BadGateway) else respond("""{"result":{}}""")
        })
        try {
            val api = LenovoApi(client, installed)
            assertFailsWith<MarketException> { api.search("demo", 0) }
            mode = "bad"
            assertFailsWith<MarketException> { api.search("demo", 0) }
            Unit
        } finally { client.close() }
    }

    private companion object {
        const val detailHtml = """
            <html><body>
            <a data-url="http://3g.lenovomm.com/w3g/yydownload/com.demo/17071?dlvc=20&amp;dlname=Demo&amp;dlsize=12345&amp;dlicon=http://img.lenovomm.com/icon.png"></a>
            <div><span class="label">当前版本：</span> <span class="text"> 2.0 </span></div>
            </body></html>
        """
    }
}
