package com.app.market.data.remote.releases

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.GithubRankingEntry
import com.app.market.domain.model.market.GithubRankingPage
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal class GithubRankingCatalog(http: HttpClient) {
    // 榜单只访问公开检索接口，避免继承其他来源的请求头或 Cookie。
    private val client = HttpClient(http.engine) {
        followRedirects = false
        expectSuccess = false
    }

    fun close() = client.close()

    suspend fun ranking(category: AppCategory, page: Int, recentlyUpdated: Boolean = false, minStars: Long = 0): GithubRankingPage {
        if (page !in 0 until MAX_RESULTS / PAGE_SIZE) return GithubRankingPage(emptyList(), false)
        val topic = if (category == AppCategory.GAMES) "android-game" else "android-app"
        val licenses = LICENSES.joinToString(" ") { "license:$it" }
        val qualifier = if (minStars > 0) " stars:>=$minStars" else ""
        return client.prepareGet("https://api.github.com/search/repositories") {
            header(HttpHeaders.UserAgent, "Trove")
            header(HttpHeaders.Accept, "application/vnd.github+json")
            parameter("q", "topic:$topic is:public fork:false archived:false $licenses$qualifier")
            parameter("sort", if (recentlyUpdated) "updated" else "stars")
            parameter("order", "desc")
            parameter("per_page", PAGE_SIZE)
            parameter("page", page + 1)
        }.execute { response ->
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
                hasMore = rows.isNotEmpty() && (page + 1) * PAGE_SIZE < total.coerceAtMost(MAX_RESULTS.toLong()),
            )
        }
    }

    /** 开发者（owner）名下的同主题仓库，按星标排序；用于 GitHub 应用的「同开发者」区块。 */
    suspend fun developer(category: AppCategory, owner: String, page: Int): GithubRankingPage {
        if (owner.isBlank()) return GithubRankingPage(emptyList(), false)
        if (page !in 0 until MAX_RESULTS / PAGE_SIZE) return GithubRankingPage(emptyList(), false)
        val topic = if (category == AppCategory.GAMES) "android-game" else "android-app"
        val licenses = LICENSES.joinToString(" ") { "license:$it" }
        return client.prepareGet("https://api.github.com/search/repositories") {
            header(HttpHeaders.UserAgent, "Trove")
            header(HttpHeaders.Accept, "application/vnd.github+json")
            parameter("q", "user:$owner topic:$topic is:public fork:false archived:false $licenses")
            parameter("sort", "stars")
            parameter("order", "desc")
            parameter("per_page", PAGE_SIZE)
            parameter("page", page + 1)
        }.execute { response ->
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
                hasMore = rows.isNotEmpty() && (page + 1) * PAGE_SIZE < total.coerceAtMost(MAX_RESULTS.toLong()),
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
        val LICENSES = setOf("mit", "apache-2.0", "gpl-2.0", "gpl-3.0", "agpl-3.0", "bsd-2-clause", "bsd-3-clause", "mpl-2.0", "unlicense", "isc", "lgpl-2.1", "lgpl-3.0")

        fun invalidResponse() = MarketException("Invalid GitHub ranking response")
    }
}
