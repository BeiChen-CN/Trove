package com.app.market.data.remote.ccplay

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

private const val DefaultPageSize = 10L
private const val CacheCapacity = 256
private const val UserAgentMobile =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

/** 虫虫助手匿名只读接入：App 网关 `v3.search.appList`，无签名无登录，下载直链在响应内。 */
internal class CcplayApi(private val client: HttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheMutex = Mutex()
    private val cache = linkedMapOf<Long, Pair<MarketAppInfo, String>>()

    suspend fun search(keyword: String, page: Int): SearchPage {
        val (entries, hasMore) = searchEntries(keyword, page)
        return SearchPage(entries.map { it.first }, hasMore = hasMore)
    }

    private suspend fun searchEntries(keyword: String, page: Int): Pair<List<Pair<MarketAppInfo, String>>, Boolean> {
        val query = keyword.trim()
        if (query.isBlank()) return emptyList<Pair<MarketAppInfo, String>>() to false
        val safePage = page.coerceAtLeast(0)
        val envelope = searchPage(query, safePage + 1)
        val rows = envelope["results"] as? JsonArray ?: throw MarketException("虫虫助手搜索结果解析失败")
        val entries = rows.mapNotNull { (it as? JsonObject)?.toEntry() }
            .sortedBy { rank(it.first.displayName, query) }
        remember(entries)
        val totalPages = envelope.number("totalPages")
        val curPage = envelope.number("curPage") ?: (safePage + 1L)
        val pageSize = envelope.number("pageSize")?.takeIf { it > 0 } ?: DefaultPageSize
        val total = envelope.number("count") ?: rows.size.toLong()
        val hasMore = rows.isNotEmpty() && if (totalPages != null && totalPages > 0) {
            curPage < totalPages
        } else {
            (safePage + 1L) * pageSize < total
        }
        return entries to hasMore
    }

    suspend fun detail(appId: Long, packageName: String): AppDetail {
        val (app, _) = resolve(appId, packageName)
        return AppDetail(
            app = app, brief = app.changeLog, introduction = app.changeLog,
            changeLog = app.changeLog, category = app.category, ageClassification = "",
            downloadCount = app.downloadCount, registrationNum = "", privacyUrl = "",
            screenshots = emptyList(), comments = emptyList(), sameDeveloperApps = emptyList(),
        )
    }

    suspend fun downloadMeta(app: MarketAppInfo): DownloadMeta {
        val (selected, url) = resolve(app.appId, app.packageName)
        if (url.isBlank()) throw MarketException("虫虫助手未提供该应用的下载链接")
        return DownloadMeta(
            appId = selected.appId, packageName = selected.packageName,
            displayName = selected.displayName, versionName = selected.versionName,
            versionCode = selected.versionCode, url = url, size = selected.apkSize,
            parts = listOf(DownloadPart(name = "base.apk", type = "base", url = url, size = selected.apkSize, hash = "")),
            installedBaseApkPath = app.installedBaseApkPath, icon = selected.icon,
            changeLog = selected.changeLog, source = AppSource.CCPLAY,
        )
    }

    private suspend fun searchPage(query: String, page: Int): JsonObject {
        val payload = buildJsonObject {
            put("v3.search.appList", buildJsonObject {
                put("q", JsonPrimitive(query))
                if (page > 1) put("page", JsonPrimitive(page))
            })
        }.toString()
        val response = client.post("https://android-api.ccplay.cc/apicenter") {
            header(HttpHeaders.UserAgent, UserAgentMobile)
            contentType(ContentType.Application.FormUrlEncoded)
            setBody("data=${payload.encodeURLParameter()}")
        }
        if (!response.status.isSuccess()) {
            throw MarketException("虫虫助手搜索失败：HTTP ${response.status.value}")
        }
        val root = runCatching { json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
            ?: throw MarketException("虫虫助手搜索结果解析失败")
        return root["v3.search.appList"] as? JsonObject
            ?: throw MarketException("虫虫助手搜索结果解析失败")
    }

    private suspend fun resolve(appId: Long, packageName: String): Pair<MarketAppInfo, String> {
        readCache(appId)?.let { return it }
        if (packageName.isNotBlank()) {
            searchEntries(packageName, 0).first
                .firstOrNull { it.first.packageName.equals(packageName, true) }
                ?.let { return it }
        }
        throw MarketException("虫虫助手未收录该应用")
    }

    private suspend fun readCache(appId: Long): Pair<MarketAppInfo, String>? = cacheMutex.withLock {
        val entry = cache.remove(appId) ?: return@withLock null
        cache[appId] = entry
        entry
    }

    private suspend fun remember(entries: List<Pair<MarketAppInfo, String>>) = cacheMutex.withLock {
        for (entry in entries) {
            val id = entry.first.appId
            cache.remove(id)
            cache[id] = entry
        }
        while (cache.size > CacheCapacity) {
            cache.remove(cache.keys.first())
        }
    }

    private fun JsonObject.toEntry(): Pair<MarketAppInfo, String>? {
        val title = text("title") ?: return null
        val appId = number("app_id") ?: return null
        val status = text("status")
        if (status != null && status != "published") return null
        val downloadType = text("download_type")
        if (downloadType != null && downloadType != "apk") return null
        val app = MarketAppInfo(
            appId = appId,
            packageName = text("package_name").orEmpty(),
            displayName = title,
            publisherName = "",
            versionName = text("version_name").orEmpty().substringBefore('_'),
            versionCode = number("version_code") ?: 0L,
            icon = text("icon").orEmpty()
                .replace(Regex("^https?://i\\d+-ws-resource\\.ccplay\\.cc/"), "https://ws-resource.ccplay.cc/"),
            apkSize = number("download_size") ?: 0L,
            ratingScore = (this["score"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            changeLog = text("summary").orEmpty(),
            openLink = "https://g.ccplay.cc/package/new/$appId.html",
            source = AppSource.CCPLAY,
            category = text("standard_category_name").orEmpty(),
            downloadCount = number("download_count") ?: 0L,
        )
        return app to text("download_url").orEmpty().upgradeDownloadHttps()
    }

    private fun rank(title: String, query: String): Int {
        val name = title.lowercase()
        val needle = query.lowercase()
        return when {
            name == needle -> 0
            name.startsWith("$needle（") || name.startsWith("$needle(") -> 1
            name.startsWith(needle) -> 2
            name.contains(needle) -> 3
            else -> 4
        }
    }
}

// 下载网关支持 HTTPS，升级协议避免在 Android 9+ 上被明文流量策略拦截。
private fun String.upgradeDownloadHttps(): String =
    if (startsWith("http://app-api.ccplay.cc/", ignoreCase = true)) {
        "https://" + substring("http://".length)
    } else this

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.number(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
