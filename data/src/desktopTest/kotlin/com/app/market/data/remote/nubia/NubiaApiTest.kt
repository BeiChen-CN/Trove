package com.app.market.data.remote.nubia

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
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NubiaApiTest {
    private val installed = InstalledPackagesRepository {
        listOf(
            InstalledPackage("com.demo", versionCode = 1L, isSystemApp = false, versionName = "1.0"),
            InstalledPackage("com.missing", versionCode = 1L, isSystemApp = false),
        )
    }

    @Test
    fun filtersAdsRanksUpgradesHttpsAndDownloads() = runBlocking {
        val bodies = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            bodies += (request.body as? TextContent)?.text.orEmpty()
            respond(
                """{"StateCode":1,"Total":10,"Data":[
                    {"ResourceId":"2","ResourceName":"Other","Resource":${resource("Other", "com.other", ad = false)}},
                    {"ResourceId":"1","ResourceName":"Demo","Resource":${resource("Demo", "com.demo", ad = false)}},
                    {"ResourceId":"3","ResourceName":"Demo Ad","Resource":${resource("Demo Ad", "com.ad", ad = true)}},
                    {"ResourceId":"4","ResourceName":"Demo","Resource":${resource("Demo", "com.demo", ad = false)}},
                    {"ResourceId":"5","ResourceName":"Extra 5","Resource":${resource("Extra 5", "com.extra5", ad = false)}},
                    {"ResourceId":"6","ResourceName":"Extra 6","Resource":${resource("Extra 6", "com.extra6", ad = false)}},
                    {"ResourceId":"7","ResourceName":"Extra 7","Resource":${resource("Extra 7", "com.extra7", ad = false)}},
                    {"ResourceId":"8","ResourceName":"Extra 8","Resource":${resource("Extra 8", "com.extra8", ad = false)}},
                    {"ResourceId":"9","ResourceName":"Extra 9","Resource":${resource("Extra 9", "com.extra9", ad = false)}}
                ]}""",
            )
        })
        try {
            val api = NubiaApi(client, installed)
            val page = api.search("demo", 0)
            assertTrue(page.hasMore)
            assertEquals(listOf(1L, 2L, 5L, 6L, 7L, 8L, 9L), page.items.map { it.appId })
            assertEquals(20L, page.items.first().versionCode)
            assertEquals("https://pp.myapp.com/icon.png", page.items.first().icon)
            assertTrue(bodies.single().contains("Sign="))
            assertTrue(bodies.single().contains("PageNo=1"))

            val meta = api.downloadMeta(page.items.first())
            assertEquals(AppSource.NUBIA, meta.source)
            assertEquals("https://imtt.dd.qq.com/demo.apk", meta.url)
            assertEquals("0123456789abcdef0123456789abcdef", meta.parts.single().hash)
        } finally { client.close() }
    }

    @Test
    fun paginationStopsOnShortLastPageAndExactMultiple() = runBlocking {
        var responseBody = ""
        val client = HttpClient(MockEngine { respond(responseBody) })
        try {
            val api = NubiaApi(client, installed)
            val nineRows = (1..9).joinToString(",") {
                """{"ResourceId":"$it","ResourceName":"App $it","Resource":${resource("App $it", "com.app$it", ad = false)}}"""
            }
            val oneRow = """{"ResourceId":"10","ResourceName":"App 10","Resource":${resource("App 10", "com.app10", ad = false)}}"""

            responseBody = """{"StateCode":1,"Total":10,"Data":[$nineRows]}"""
            assertTrue(api.search("app", 0).hasMore)

            responseBody = """{"StateCode":1,"Total":10,"Data":[$oneRow]}"""
            assertFalse(api.search("app", 1).hasMore)

            responseBody = """{"StateCode":1,"Total":18,"Data":[$nineRows]}"""
            assertFalse(api.search("app", 1).hasMore)
        } finally { client.close() }
    }

    @Test
    fun packageLookupDrivesDetailAndUpdates() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            val body = (request.body as? TextContent)?.text.orEmpty()
            if (body.contains("com.demo")) {
                respond("""{"StateCode":1,"Data":${resource("Demo", "com.demo", ad = false, detail = true)}}""")
            } else {
                respond("""{"StateCode":1,"Data":null}""")
            }
        })
        try {
            val api = NubiaApi(client, installed)
            val detail = api.detail(0L, "com.demo")
            assertEquals("Demo description", detail.introduction)
            assertEquals(1, detail.screenshots.size)
            assertEquals("https://pp.myapp.com/shot.png", detail.screenshots.single().url)

            val updates = api.checkUpdates()
            assertEquals(listOf("com.demo"), updates.map { it.packageName })
            assertEquals(1L, updates.single().installedVersionCode)

            val manual = api.checkManualUpdate(ManualUpdateRequest("com.demo", versionCode = 20L))
            assertEquals(ManualUpdateStatus.RECOGNIZED_NO_UPDATE, manual.status)
            val missing = api.checkManualUpdate(ManualUpdateRequest("com.missing", versionCode = 1L))
            assertEquals(ManualUpdateStatus.NOT_FOUND, missing.status)
        } finally { client.close() }
    }

    @Test
    fun propagatesHttpAndStateErrors() = runBlocking {
        var mode = "http"
        val client = HttpClient(MockEngine {
            if (mode == "http") respond("fail", HttpStatusCode.BadGateway)
            else respond("""{"StateCode":1002,"StateMsg":"bad"}""")
        })
        try {
            val api = NubiaApi(client, installed)
            assertFailsWith<MarketException> { api.search("demo", 0) }
            mode = "state"
            assertFailsWith<MarketException> { api.search("demo", 0) }
            Unit
        } finally { client.close() }
    }

    private fun resource(name: String, packageName: String, ad: Boolean, detail: Boolean = false): String = """
        {
            "SoftName":"$name","PackageName":"$packageName","RealStars":4.0,
            "RealDownloadNumber":1000,"AdSoft":$ad,"OneWord":"brief",
            ${if (detail) """"Description":"Demo description","AgeGradeDesc":"16+","SoftId":1,""" else ""}
            "Category":{"Name":"Tools"},
            "Developer":{"DeveloperName":"Demo Inc"},
            "SoftItem":{
                "SoftId":1,"VersionName":"2.0","VersionCode":"20","IsAd":0,
                "Icon":{"Px78":"http://pp.myapp.com/icon.png"},
                "Screenshots":["http://pp.myapp.com/shot.png"],
                "DownloadUrl":{
                    "FileUrl":"http://imtt.dd.qq.com/demo.apk",
                    "FileSize":12345,
                    "FileMd5":"0123456789abcdef0123456789abcdef"
                }
            }
        }
    """.trimIndent()
}
