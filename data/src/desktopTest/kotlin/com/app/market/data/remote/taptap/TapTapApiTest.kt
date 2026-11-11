package com.app.market.data.remote.taptap

import io.ktor.client.HttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TapTapApiTest {
    @Test
    fun parsesRankingAppsAndPagination() {
        val client = HttpClient()
        try {
            val api = TapTapApi(client, Json)
            val (items, hasMore) = api.parseTapTapRanking(Json.parseToJsonElement(RankingPayload).jsonObject)
            assertTrue(hasMore)
            assertEquals(listOf("game.one", "game.two"), items.map { it.packageName })
            assertEquals(42L, items[0].appId)
            assertEquals("First", items[0].displayName)
            assertEquals("icon", items[0].icon)
            assertEquals(9.2, items[0].rating)
            assertEquals("RPG / Action", items[0].category)
            assertEquals(123L, items[0].downloadCount)
            assertEquals("game.two", items[1].displayName)
            val (empty, more) = api.parseTapTapRanking(Json.parseToJsonElement("""{"data":{"list":[],"next_page":""}}""").jsonObject)
            assertTrue(empty.isEmpty())
            assertEquals(false, more)
        } finally {
            client.close()
        }
    }

    @Test
    fun parsesReviewsFromWebResponse() {
        val root = Json.parseToJsonElement(ReviewPayload).jsonObject
        val comments = parseTapTapComments(root)

        assertEquals(2, comments.items.size)
        assertEquals(2L, comments.totalCount)
        assertEquals("清珍", comments.items.first().userName)
        assertEquals(4.0, comments.items.first().score)
        assertEquals("游戏很好玩", comments.items.first().content)
        assertEquals("TapTap 用户", comments.items.last().userName)
        assertTrue(comments.items.last().content.contains("五星"))
    }
}

private const val RankingPayload = """
{"data":{"next_page":"https://api.taptapdada.com/app-top/v2/hits?from=2","list":[
 {"type":"app","app":{"id":42,"identifier":"game.one","title":"First","icon":{"url":"icon"},"stat":{"rating":{"score":"9.2"},"hits_total":123},"tags":[{"value":"RPG"},{"value":"Action"}]}},
 {"type":"ad","app":{"id":43,"identifier":"skip.ad"}},
 {"type":"app","app":{"id":44,"identifier":""}},
 {"type":"app","app":{"id":45,"identifier":"game.two"}},
 null
]}}
"""

private const val ReviewPayload = """
{"data":{"list":[
 {"moment":{"author":{"user":{"name":"清珍"}},"review":{"score":4,"contents":{"text":"游戏很好玩"}}}},
 {"moment":{"author":{"user":{"name":""}},"review":{"score":5,"contents":{"text":"<b>五星</b>"}}}}
]}}
"""
