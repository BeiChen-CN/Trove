package com.app.market.data.remote.releases

import com.app.market.data.download.NetworkMetering
import com.app.market.domain.exception.GithubRankingRateLimitException
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppCategory
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GithubRankingCatalogTest {
    @Test
    fun ranksPublicAndroidRepositoriesByStarsWithoutInheritedCredentials() = runBlocking {
        val topics = mutableListOf<String>()
        val engine = MockEngine { request ->
            assertEquals("https", request.url.protocol.name)
            assertEquals("api.github.com", request.url.host)
            assertEquals("/search/repositories", request.url.encodedPath)
            assertEquals("stars", request.url.parameters["sort"])
            assertEquals("desc", request.url.parameters["order"])
            assertEquals("20", request.url.parameters["per_page"])
            assertEquals((topics.size + 1).toString(), request.url.parameters["page"])
            assertNull(request.headers[HttpHeaders.Authorization])
            assertNull(request.headers[HttpHeaders.Cookie])
            val query = requireNotNull(request.url.parameters["q"])
            assertTrue("is:public fork:false archived:false" in query)
            assertTrue("license:mit" in query)
            topics += query.substringBefore(' ')
            respond(page(30, row("Owner/Example"), row("owner/example"), row("owner/private", private = true),
                row("owner/closed", license = "other"), row("owner/external", host = "example.com")))
        }
        HttpClient(engine) {
            defaultRequest {
                header(HttpHeaders.Authorization, "Bearer unused")
                header(HttpHeaders.Cookie, "session=unused")
            }
        }.use { client ->
            withCatalog(client) { catalog ->
                assertTrue(catalog.ranking(AppCategory.APPS, -1).items.isEmpty())
                assertTrue(catalog.ranking(AppCategory.GAMES, 50).items.isEmpty())
                val first = catalog.ranking(AppCategory.APPS, 0)
                assertTrue(first.hasMore)
                val entry = first.items.single()
                assertEquals("https://github.com/Owner/Example", entry.repoUrl)
                assertEquals("Example", entry.name)
                assertEquals(4_294_967_296L, entry.stars)
                assertFalse(catalog.ranking(AppCategory.GAMES, 1).hasMore)
            }
        }
        assertEquals(listOf("topic:android-app", "topic:android-game"), topics)
    }

    @Test
    fun boundsPageCountAndRejectsRedirectsAndOversizedBodies() = runBlocking {
        var requests = 0
        HttpClient(MockEngine {
            when (++requests) {
                1 -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.test/feed"))
                2 -> respond("", headers = headersOf(HttpHeaders.ContentLength, (1024 * 1024 + 1).toString()))
                3 -> respond(ByteReadChannel(ByteArray(1024 * 1024 + 1)))
                4 -> respond("{")
                else -> respond(page(5000, row("owner/repo")))
            }
        }).use { client ->
            withCatalog(client) { catalog ->
                repeat(4) { assertFailsWith<MarketException> { catalog.ranking(AppCategory.APPS, 0) } }
                assertFalse(catalog.ranking(AppCategory.APPS, 49).hasMore)
                assertTrue(catalog.ranking(AppCategory.APPS, 50).items.isEmpty())
            }
        }
        assertEquals(5, requests)
    }

    @Test
    fun rankingPassesStarThresholdInQuery() = runBlocking {
        val queries = mutableListOf<String>()
        HttpClient(MockEngine { request ->
            queries += requireNotNull(request.url.parameters["q"])
            respond(page(2, row("owner/small"), row("owner/big")))
        }).use { client ->
            withCatalog(client) { catalog ->
                assertFalse(catalog.ranking(AppCategory.APPS, 0, minStars = 1_000).items.isEmpty())
                assertFalse(catalog.ranking(AppCategory.APPS, 0, minStars = 0).items.isEmpty())
            }
        }
        assertTrue("stars:>=1000" in queries[0])
        assertFalse("stars:" in queries[1])
    }

    @Test
    fun developerQueriesOwnerTopicAndSortsByStars() = runBlocking {
        var query = ""
        HttpClient(MockEngine { request ->
            assertEquals("/search/repositories", request.url.encodedPath)
            assertEquals("stars", request.url.parameters["sort"])
            query = requireNotNull(request.url.parameters["q"])
            respond(page(1, row("Owner/Other"), row("owner/self")))
        }).use { client ->
            withCatalog(client) { catalog ->
                val result = catalog.developer(AppCategory.APPS, "owner", 0)
                assertEquals(listOf("Owner/Other", "owner/self"), result.items.map { it.repository })
            }
        }
        assertTrue("user:owner" in query)
        assertTrue("topic:android-app" in query)
    }

    @Test
    fun prefetchAndRefreshAreScopedByCategorySortingThresholdAndPage() = runBlocking {
        var now = 1000L
        var requests = 0
        HttpClient(MockEngine { request ->
            val sort = request.url.parameters["sort"]
            respond(page(50, row("owner/$sort-${++requests}")))
        }).use { client ->
            withCatalog(client, nowSeconds = { now }) { catalog ->
                catalog.prefetch(AppCategory.APPS, 0)
                assertEquals("stars-1", catalog.ranking(AppCategory.APPS, 0).items.single().name)
                assertEquals("stars-2", catalog.ranking(AppCategory.APPS, 1).items.single().name)
                assertEquals("updated-3", catalog.ranking(AppCategory.APPS, 0, recentlyUpdated = true).items.single().name)
                assertEquals("stars-4", catalog.ranking(AppCategory.GAMES, 0).items.single().name)
                assertEquals("stars-5", catalog.ranking(AppCategory.APPS, 0, minStars = 1000).items.single().name)
                assertEquals("stars-6", catalog.ranking(AppCategory.APPS, 0, refresh = true).items.single().name)
                assertEquals("stars-7", catalog.ranking(AppCategory.APPS, 1).items.single().name)
                assertEquals("updated-3", catalog.ranking(AppCategory.APPS, 0, recentlyUpdated = true).items.single().name)
                now += 299
                assertEquals("stars-6", catalog.ranking(AppCategory.APPS, 0).items.single().name)
                now++
                assertEquals("stars-8", catalog.ranking(AppCategory.APPS, 0).items.single().name)
            }
        }
    }

    @Test
    fun evictsOldPagesAndReservesRequestsForForegroundPagination() = runBlocking {
        var requests = 0
        HttpClient(MockEngine { respond(page(500, row("owner/repo-${++requests}"))) }).use { client ->
            withCatalog(client) { catalog ->
                repeat(5) { catalog.prefetch(AppCategory.APPS, it) }
                assertEquals(3, requests)
                repeat(17) { catalog.ranking(AppCategory.APPS, it) }
                assertEquals(17, requests)
                assertEquals("repo-18", catalog.ranking(AppCategory.APPS, 0).items.single().name)
                assertEquals("repo-17", catalog.ranking(AppCategory.APPS, 16).items.single().name)
            }
        }
    }

    @Test
    fun changingToMeteredCancelsOnlyPrefetchWhenForegroundHasJoined() = runBlocking {
        val network = object : NetworkMetering {
            override val changes = MutableStateFlow(true)
            override fun isMetered() = changes.value
        }
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var requests = 0
        HttpClient(MockEngine {
            requests++
            started.complete(Unit)
            release.await()
            respond(page(1, row("owner/repo")))
        }).use { client ->
            withCatalog(client, network) { catalog ->
                catalog.prefetch(AppCategory.APPS, 0)
                assertEquals(0, requests)
                network.changes.value = false
                withTimeout(5000) {
                    val prefetch = async { catalog.prefetch(AppCategory.APPS, 0) }
                    started.await()
                    val foreground = async(start = CoroutineStart.UNDISPATCHED) { catalog.ranking(AppCategory.APPS, 0) }
                    network.changes.value = true
                    prefetch.join()
                    assertTrue(prefetch.isCancelled)
                    release.complete(Unit)
                    assertEquals("owner/repo", foreground.await().items.single().repository)
                }
                assertEquals(1, requests)
            }
        }
    }

    @Test
    fun cancelledAndFailedPrefetchDoNotPoisonForegroundRetry() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var attempts = 0
        HttpClient(MockEngine {
            when (++attempts) {
                1 -> {
                    started.complete(Unit)
                    release.await()
                    respond(page(1, row("owner/stale")))
                }
                2 -> respond("", HttpStatusCode.ServiceUnavailable)
                else -> respond(page(1, row("owner/fresh")))
            }
        }).use { client ->
            withCatalog(client) { catalog ->
                withTimeout(5000) {
                    val cancelled = async { catalog.prefetch(AppCategory.GAMES, 0) }
                    started.await()
                    cancelled.cancelAndJoin()
                    release.complete(Unit)
                }
                assertFailsWith<MarketException> { catalog.prefetch(AppCategory.GAMES, 0) }
                assertEquals("fresh", catalog.ranking(AppCategory.GAMES, 0).items.single().name)
            }
        }
    }

    @Test
    fun forbiddenOnlyBlocksRetriesWhenGithubReportsAnExhaustedQuota() = runBlocking {
        var requests = 0
        HttpClient(MockEngine {
            when (++requests) {
                1 -> respond("", HttpStatusCode.Forbidden)
                else -> respond("", HttpStatusCode.Forbidden, headersOf("X-RateLimit-Remaining", "0"))
            }
        }).use { client ->
            withCatalog(client) { catalog ->
                assertFailsWith<MarketException> { catalog.ranking(AppCategory.APPS, 0) }
                assertFailsWith<GithubRankingRateLimitException> { catalog.ranking(AppCategory.APPS, 0) }
                assertFailsWith<GithubRankingRateLimitException> { catalog.ranking(AppCategory.GAMES, 0) }
                assertEquals(2, requests)
            }
        }
    }

    @Test
    fun respectsSearchQuotaAndRetryAfterAcrossCategoriesAndDeveloperSearch() = runBlocking {
        var now = 1000L
        var requests = 0
        HttpClient(MockEngine {
            when (++requests) {
                1 -> respond(page(30, row("owner/app")), headers = headersOf("X-RateLimit-Remaining", "2"))
                2 -> respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "120"))
                3 -> respond(page(1, row("owner/game")), headers = headersOf(
                    "X-RateLimit-Remaining" to listOf("0"), "X-RateLimit-Reset" to listOf("1150"),
                ))
                else -> respond(page(1, row("owner/other")))
            }
        }).use { client ->
            withCatalog(client, nowSeconds = { now }) { catalog ->
                catalog.ranking(AppCategory.APPS, 0)
                catalog.prefetch(AppCategory.APPS, 1)
                assertEquals(1, requests)
                assertFailsWith<GithubRankingRateLimitException> { catalog.ranking(AppCategory.APPS, 1) }
                assertEquals("app", catalog.ranking(AppCategory.APPS, 0).items.single().name)
                now = 1119
                catalog.prefetch(AppCategory.GAMES, 0)
                assertFailsWith<GithubRankingRateLimitException> { catalog.developer(AppCategory.APPS, "owner", 0) }
                assertEquals(2, requests)
                now = 1120
                catalog.prefetch(AppCategory.GAMES, 0)
                assertEquals("game", catalog.ranking(AppCategory.GAMES, 0).items.single().name)
                assertFailsWith<GithubRankingRateLimitException> { catalog.ranking(AppCategory.APPS, 1) }
                now = 1150
                assertEquals("other", catalog.ranking(AppCategory.APPS, 1).items.single().name)
                assertEquals(4, requests)
            }
        }
    }

    private suspend fun withCatalog(
        client: HttpClient,
        network: NetworkMetering = NetworkMetering { false },
        nowSeconds: () -> Long = { 1000L },
        block: suspend (GithubRankingCatalog) -> Unit,
    ) {
        val catalog = GithubRankingCatalog(client, network, nowSeconds)
        try {
            block(catalog)
        } finally {
            catalog.close()
        }
    }

    private fun page(count: Int, vararg rows: String): String =
        """{"total_count":$count,"items":[${rows.joinToString(",")}]}"""

    private fun row(
        repository: String,
        private: Boolean = false,
        license: String = "mit",
        host: String = "github.com",
    ): String = """{"name":"${repository.substringAfter('/')}","html_url":"https://$host/$repository",
        "private":$private,"stargazers_count":4294967296,"license":{"key":"$license"}}"""
}
