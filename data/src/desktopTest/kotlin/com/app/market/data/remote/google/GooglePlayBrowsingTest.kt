package com.app.market.data.remote.google

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.CategoryOption
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.decodeURLQueryComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GooglePlayBrowsingTest {
    @Test
    fun discoversDistinctCategoriesForAppsAndGames() = runBlocking {
        val client = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("play.google.com", request.url.host)
            assertEquals("/_/PlayStoreUi/data/batchexecute", request.url.encodedPath)
            assertEquals("en", request.url.parameters["hl"])
            assertEquals("US", request.url.parameters["gl"])
            val types = "[[null,null,null,$appCategories],[null,null,null,$gameCategories]]"
            val payload = "[[null,[[null,null,null,$types]]]]"
            respond(frame("KT5WVe", "CategoryBuilder", payload))
        })
        try {
            val helper = GooglePlayBrowsing(client)
            val apps = helper.options(AppCategory.APPS)
            val games = helper.options(AppCategory.GAMES)
            assertEquals(CategoryOption("overview", "All apps"), apps.first())
            assertEquals(CategoryOption("overview", "All games"), games.first())
            val charts = listOf("chart:free", "chart:paid", "chart:grossing")
            assertEquals(charts, apps.drop(1).take(3).map { it.id })
            assertEquals(charts, games.drop(1).take(3).map { it.id })
            assertEquals(listOf(CategoryOption("PRODUCTIVITY", "Productivity")), apps.drop(4))
            assertEquals(listOf(CategoryOption("GAME_ACTION", "Action")), games.drop(4))
        } finally {
            client.close()
        }
    }

    @Test
    fun rejectsMismatchedCategoryAndDoesNotRequestPagesBeyondChart() = runBlocking {
        val client = HttpClient(MockEngine { error("Unexpected request") })
        try {
            val helper = GooglePlayBrowsing(client)
            assertFailsWith<MarketException> { helper.browse(AppCategory.APPS, "GAME_ACTION", 0) }
            assertFailsWith<MarketException> { helper.browse(AppCategory.GAMES, "https://example.com", 0) }
            val next = helper.browse(AppCategory.GAMES, "chart:free", 1)
            assertTrue(next.items.isEmpty())
            assertFalse(next.hasMore)
            assertTrue(helper.browse(AppCategory.APPS, null, -1).items.isEmpty())
        } finally {
            client.close()
        }
    }

    @Test
    fun sendsRequestedChartAndSurfacesInvalidResponse() = runBlocking<Unit> {
        val client = HttpClient(MockEngine { request ->
            val requestBody = request.body as OutgoingContent.ByteArrayContent
            val decoded = requestBody.bytes().decodeToString().decodeURLQueryComponent(plusIsSpace = true)
            assertContains(decoded, "topselling_paid")
            assertContains(decoded, "GAME")
            respond("<html>Unrecognised</html>", HttpStatusCode.OK)
        })
        try {
            assertFailsWith<MarketException> { GooglePlayBrowsing(client).browse(AppCategory.GAMES, "chart:paid", 0) }
        } finally {
            client.close()
        }
    }

    @Test
    fun preservesCoroutineCancellation() = runBlocking<Unit> {
        val client = HttpClient(MockEngine { throw CancellationException("Cancelled") })
        try {
            assertFailsWith<CancellationException> { GooglePlayBrowsing(client).options(AppCategory.APPS) }
        } finally {
            client.close()
        }
    }

    private fun frame(rpc: String, tag: String, payload: String): String =
        ")]}'\n\n[[\"wrb.fr\",\"$rpc\",${JsonPrimitive(payload)},null,null,null,\"$tag@$tag\"]]\n"

    private val appCategories = """[
        [null,["/store/apps/category/PRODUCTIVITY","Productivity"]],
        [null,["/store/apps?cat=PRODUCTIVITY","Duplicate"]],
        [null,["/store/apps/category/GAME_ACTION","Misplaced game"]]
    ]""".trimIndent().replace("\n", "")

    private val gameCategories = """[
        [null,["/store/games?scat=GAME_ACTION","Action"]],
        [null,["/store/apps/category/TOOLS","Misplaced app"]]
    ]""".trimIndent().replace("\n", "")
}
