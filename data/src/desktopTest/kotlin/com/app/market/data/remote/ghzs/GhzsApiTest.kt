package com.app.market.data.remote.ghzs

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
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class GhzsApiTest {
    @Test
    fun parsesResultsRanksAssignsStablePositiveAppIdsAndResolvesColdCache() = runBlocking {
        val client = HttpClient(MockEngine {
            respond(
                """[
                    {"_id":"5da0575b50497b07f50ac471","name":"Other Star","new_star":8.0,"download":100,"icon":"https://and-static.ghzs.com/1.png",
                     "apk":[{"package":"com.other","version":"1.0_cn","version_code":10,"size":"1.5G","url":"https://down-and.ghzs.com?id=1"}]},
                    {"_id":"611a244734d36e62e5633922","name":"Star","new_star":9.0,"download":200,"brief":"hello",
                     "zone_setting":{"status":"on","link":"https://ghzs.com/star"},
                     "apk":[{"package":"com.star","version":"2.3","version_code":23,"size":"512M","url":"https://down-and.ghzs.com?id=2"}]},
                    {"_id":"bad","name":"Broken","apk":"not-an-array"}
                ]""",
            )
        })
        try {
            val api = GhzsApi(client)
            assertTrue(api.search(" ", 0).items.isEmpty())
            assertTrue(api.search("star", -1).items.isEmpty())
            assertTrue(api.search("star", 1).items.isEmpty())

            val page = api.search("star", 0)
            assertFalse(page.hasMore)
            assertEquals(listOf("com.star", "com.other"), page.items.map { it.packageName })
            val star = page.items.first()
            assertTrue(star.appId > 0L)
            assertNotEquals(star.appId, page.items.last().appId)
            assertEquals(4.5, star.ratingScore)
            assertEquals(512L * 1024 * 1024, star.apkSize)
            assertEquals("https://ghzs.com/star", star.openLink)
            assertEquals("1.0", page.items.last().versionName)
            assertEquals((1.5 * 1024 * 1024 * 1024).toLong(), page.items.last().apkSize)

            val meta = api.downloadMeta(star)
            assertEquals(AppSource.GHZS, meta.source)
            assertEquals("https://down-and.ghzs.com?id=2", meta.url)
        } finally { client.close() }
    }

    @Test
    fun coldCacheLookupAndErrorHandling() = runBlocking {
        var mode = "ok"
        val client = HttpClient(MockEngine {
            when (mode) {
                "ok" -> respond(
                    """[{"_id":"611a244734d36e62e5633922","name":"Star",
                        "apk":[{"package":"com.star","version":"2.3","version_code":23,"size":"10K","url":"https://down-and.ghzs.com?id=2"}]}]""",
                )
                "http" -> respond("error", HttpStatusCode.ServiceUnavailable)
                else -> respond("""{"error":"not-array"}""")
            }
        })
        try {
            val api = GhzsApi(client)
            val detail = api.detail(999L, "com.star")
            assertEquals("Star", detail.app.displayName)
            assertEquals(10L * 1024, detail.app.apkSize)

            mode = "http"
            assertFailsWith<MarketException> { api.search("star", 0) }

            mode = "bad"
            assertFailsWith<MarketException> { api.search("star", 0) }
            Unit
        } finally { client.close() }
    }
}
