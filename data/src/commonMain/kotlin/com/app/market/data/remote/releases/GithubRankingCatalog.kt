package com.app.market.data.remote.releases

import com.app.market.data.download.NetworkMetering
import com.app.market.domain.exception.GithubRankingRateLimitException
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.GithubRankingEntry
import com.app.market.domain.model.market.GithubRankingPage
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.time.Clock

internal class GithubRankingCatalog(
    http: HttpClient,
    private val network: NetworkMetering,
    private val nowSeconds: () -> Long = { Clock.System.now().epochSeconds },
) {
    // 榜单只访问公开检索接口，避免继承其他来源的请求头或 Cookie。
    private val client = HttpClient(http.engine) {
        followRedirects = false
        expectSuccess = false
    }

    private data class Ranking(val category: AppCategory, val recentlyUpdated: Boolean, val minStars: Long)
    private data class Key(val ranking: Ranking, val page: Int)
    private data class Cached(val page: GithubRankingPage, val fetchedAt: Long)
    private class Request(val result: Deferred<GithubRankingPage>, var readers: Int = 1)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val cache = linkedMapOf<Key, Cached>()
    private val pending = mutableMapOf<Key, Request>()
    private val prefetchTimes = ArrayDeque<Long>()
    private var limitedUntil = 0L
    private var prefetchPausedUntil = 0L

    fun close() {
        scope.cancel()
        client.close()
    }

    suspend fun ranking(
        category: AppCategory, page: Int, recentlyUpdated: Boolean = false, minStars: Long = 0, refresh: Boolean = false,
    ): GithubRankingPage {
        if (page !in 0 until MAX_RESULTS / PAGE_SIZE) return GithubRankingPage(emptyList(), false)
        val key = Key(Ranking(category, recentlyUpdated, minStars), page)
        return checkNotNull(load(key, refresh, prefetch = false))
    }

    suspend fun prefetch(category: AppCategory, page: Int, recentlyUpdated: Boolean = false, minStars: Long = 0) {
        if (page !in 0 until MAX_RESULTS / PAGE_SIZE || network.isMetered()) return
        coroutineScope {
            // 切换到计费网络时只撤销预取，已加入同一请求的前台读者仍可继续。
            val monitor = launch(start = CoroutineStart.UNDISPATCHED) {
                if (network.changes.firstOrNull { it } == true) this@coroutineScope.cancel()
            }
            try {
                ensureActive()
                load(Key(Ranking(category, recentlyUpdated, minStars), page), refresh = false, prefetch = true)
            } finally {
                monitor.cancel()
            }
        }
    }

    private suspend fun load(key: Key, refresh: Boolean, prefetch: Boolean): GithubRankingPage? {
        val request = mutex.withLock {
            val now = nowSeconds()
            if (refresh) {
                // 刷新后翻页不能拼入旧榜单，正在返回的旧页也不能再写回缓存。
                cache.keys.removeAll { it.ranking == key.ranking }
                pending.keys.removeAll { it.ranking == key.ranking && it != key }
            } else {
                cache[key]?.takeIf { now - it.fetchedAt in 0 until TTL_SECONDS }?.let { return it.page }
            }
            pending[key]?.let {
                it.readers++
                return@withLock it
            }
            if (prefetch) {
                while (prefetchTimes.isNotEmpty() && now - prefetchTimes.first() >= 60) prefetchTimes.removeFirst()
                if (now < prefetchPausedUntil || prefetchTimes.size >= PREFETCH_PER_MINUTE) return null
                prefetchTimes.addLast(now)
            }
            if (now < limitedUntil) throw GithubRankingRateLimitException()
            Request(scope.async(start = CoroutineStart.LAZY) { fetch(key) }).also { pending[key] = it }
        }
        var result: GithubRankingPage? = null
        try {
            result = request.result.await()
            return result
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    // 最后一个读者离开时才取消 HTTP；失败和取消都不会产生缓存。
                    val lastReader = --request.readers == 0
                    if (lastReader && result == null) request.result.cancel()
                    if (pending[key] === request && (lastReader || result != null)) {
                        pending.remove(key)
                        result?.let {
                            cache.remove(key)
                            if (cache.size >= CACHE_PAGES) cache.remove(cache.keys.first())
                            cache[key] = Cached(it, nowSeconds())
                        }
                    }
                }
            }
        }
    }

    /** 开发者（owner）名下的同主题仓库，按星标排序；与榜单共享 GitHub 检索额度。 */
    suspend fun developer(category: AppCategory, owner: String, page: Int): GithubRankingPage {
        if (owner.isBlank() || page !in 0 until MAX_RESULTS / PAGE_SIZE) return GithubRankingPage(emptyList(), false)
        mutex.withLock { if (nowSeconds() < limitedUntil) throw GithubRankingRateLimitException() }
        return fetch(Key(Ranking(category, recentlyUpdated = false, minStars = 0), page), owner)
    }

    private suspend fun recordQuota(response: HttpResponse) {
        val remaining = response.headers["X-RateLimit-Remaining"]?.toIntOrNull()
        val retry = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull() ?: 0
        val limited = response.status.value == 429 || response.status.value == 403 && (remaining == 0 || retry > 0)
        if (!limited && (remaining == null || remaining > RESERVED_REQUESTS)) return
        val now = nowSeconds()
        val reset = response.headers["X-RateLimit-Reset"]?.toLongOrNull() ?: 0
        val until = maxOf(reset, now + retry).takeIf { it > now } ?: (now + 60)
        mutex.withLock {
            prefetchPausedUntil = maxOf(prefetchPausedUntil, until)
            if (limited || remaining == 0) limitedUntil = maxOf(limitedUntil, until)
        }
        if (limited) throw GithubRankingRateLimitException()
    }

    private suspend fun fetch(key: Key, owner: String? = null): GithubRankingPage {
        val (category, recentlyUpdated, minStars) = key.ranking
        val topic = if (category == AppCategory.GAMES) "android-game" else "android-app"
        val user = if (owner == null) "" else "user:$owner "
        val qualifier = if (minStars > 0) " stars:>=$minStars" else ""
        return client.prepareGet("https://api.github.com/search/repositories") {
            header(HttpHeaders.UserAgent, "Trove")
            header(HttpHeaders.Accept, "application/vnd.github+json")
            parameter("q", "${user}topic:$topic is:public fork:false archived:false $LICENSE_QUERY$qualifier")
            parameter("sort", if (recentlyUpdated) "updated" else "stars")
            parameter("order", "desc")
            parameter("per_page", PAGE_SIZE)
            parameter("page", key.page + 1)
        }.execute { response ->
            recordQuota(response)
            if (!response.status.isSuccess()) {
                throw MarketException("GitHub ranking request failed: HTTP ${response.status.value}")
            }
            if ((response.contentLength() ?: 0) > MAX_BYTES) throw invalidResponse()
            val channel = response.bodyAsChannel()
            val bytes = ByteArray(MAX_BYTES + 1)
            var size = 0
            while (size < bytes.size) {
                val count = channel.readAvailable(bytes, size, bytes.size - size)
                if (count < 0) break
                size += count
            }
            if (size > MAX_BYTES) throw invalidResponse()
            val root = try {
                Json.parseToJsonElement(bytes.decodeToString(endIndex = size)) as? JsonObject
            } catch (error: SerializationException) {
                throw MarketException("Invalid GitHub ranking JSON", error)
            } ?: throw invalidResponse()
            val rows = root["items"] as? JsonArray ?: throw invalidResponse()
            val total = (root["total_count"] as? JsonPrimitive)?.longOrNull ?: throw invalidResponse()
            GithubRankingPage(
                items = rows.mapNotNull { (it as? JsonObject)?.toRankingEntry() }.distinctBy { it.repository.lowercase() },
                hasMore = rows.isNotEmpty() && (key.page + 1) * PAGE_SIZE < total.coerceAtMost(MAX_RESULTS.toLong()),
            )
        }
    }

    private fun JsonObject.toRankingEntry(): GithubRankingEntry? {
        if ((get("private") as? JsonPrimitive)?.content != "false") return null
        val license = (get("license") as? JsonObject)?.text("key")
        if (license !in LICENSES) return null
        val ref = parseReleaseRepository(AppSource.GITHUB, text("html_url").orEmpty()) ?: return null
        val stars = (get("stargazers_count") as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 } ?: return null
        val owner = get("owner") as? JsonObject
        val avatar = owner?.text("avatar_url")?.takeIf {
            it.startsWith("https://avatars.githubusercontent.com/u/")
        }.orEmpty()
        return GithubRankingEntry(ref.path, text("name") ?: ref.path.substringAfterLast('/'), avatar, stars)
    }

    private fun JsonObject.text(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private companion object {
        const val PAGE_SIZE = 20
        const val MAX_RESULTS = 1_000
        const val MAX_BYTES = 1024 * 1024
        const val CACHE_PAGES = 16
        const val TTL_SECONDS = 5 * 60L
        const val PREFETCH_PER_MINUTE = 3
        const val RESERVED_REQUESTS = 2
        val LICENSES = setOf("mit", "apache-2.0", "gpl-2.0", "gpl-3.0", "agpl-3.0", "bsd-2-clause", "bsd-3-clause", "mpl-2.0", "unlicense", "isc", "lgpl-2.1", "lgpl-3.0")
        val LICENSE_QUERY = LICENSES.joinToString(" ") { "license:$it" }

        fun invalidResponse() = MarketException("Invalid GitHub ranking response")
    }
}
