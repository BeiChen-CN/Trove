package com.app.market.data.remote.ccplay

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

class CcplayApiTest {
    @Test
    fun filtersRanksAndUpgradesDownloadAndIconHttps() = runBlocking {
        val client = HttpClient(MockEngine {
            respond(
                """{"v3.search.appList":{
                    "count":32,"totalPages":2,"curPage":2,"pageSize":20,
                    "results":[
                        {"app_id":1,"title":"Other Demo","package_name":"com.other","status":"published","download_type":"apk","download_url":"http://app-api.ccplay.cc/dl/1"},
                        {"app_id":2,"title":"Demo","package_name":"com.demo","status":"published","download_type":"apk","version_name":"2.0_mod","icon":"http://i2-ws-resource.ccplay.cc/icon.png","download_url":"http://app-api.ccplay.cc/dl/2"},
                        {"app_id":3,"title":"Draft","package_name":"com.draft","status":"draft","download_type":"apk","download_url":"http://app-api.ccplay.cc/dl/3"},
                        {"app_id":4,"title":"NonApk","package_name":"com.xapk","status":"published","download_type":"xapk","download_url":"http://app-api.ccplay.cc/dl/4"}
                    ]
                }}""",
            )
        })
        try {
            val api = CcplayApi(client)
            val page = api.search("demo", 1)
            // 最后一页虽返回条数少于 pageSize，curPage == totalPages 应正确判为无下一页
            assertFalse(page.hasMore)
            assertEquals(listOf(2L, 1L), page.items.map { it.appId })
            assertEquals("2.0", page.items.first().versionName)
            assertEquals("https://ws-resource.ccplay.cc/icon.png", page.items.first().icon)

            val meta = api.downloadMeta(page.items.first())
            assertEquals(AppSource.CCPLAY, meta.source)
            assertEquals("https://app-api.ccplay.cc/dl/2", meta.url)
        } finally { client.close() }
    }

    @Test
    fun handlesFallbackPaginationNegativePageAndErrors() = runBlocking {
        var mode = "first"
        val client = HttpClient(MockEngine {
            when (mode) {
                "first" -> respond(
                    """{"v3.search.appList":{"count":15,"pageSize":10,"results":[
                        {"app_id":10,"title":"A","package_name":"com.a","download_url":""}
                    ]}}""",
                )
                "last" -> respond(
                    """{"v3.search.appList":{"count":15,"pageSize":10,"results":[
                        {"app_id":11,"title":"B","package_name":"com.b","download_url":"https://app-api.ccplay.cc/dl/11"}
                    ]}}""",
                )
                "http" -> respond("fail", HttpStatusCode.BadGateway)
                else -> respond("""{"v3.search.appList":"bad"}""")
            }
        })
        try {
            val api = CcplayApi(client)
            val first = api.search("a", -3)
            assertTrue(first.hasMore)
            assertFailsWith<MarketException> { api.downloadMeta(first.items.single()) }

            mode = "last"
            val last = api.search("a", 1)
            assertFalse(last.hasMore)

            mode = "http"
            assertFailsWith<MarketException> { api.search("a", 0) }

            mode = "bad"
            assertFailsWith<MarketException> { api.search("a", 0) }
            Unit
        } finally { client.close() }
    }
}
