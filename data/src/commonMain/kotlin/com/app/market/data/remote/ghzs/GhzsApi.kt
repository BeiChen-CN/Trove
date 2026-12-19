package com.app.market.data.remote.ghzs

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

private const val PageSize = 20
private const val CacheCapacity = 256
private const val UserAgentMobile =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

/** 光环助手匿名只读接入：公开搜索 JSON，下载直链在响应内，无签名无登录。 */
internal class GhzsApi(private val client: HttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheMutex = Mutex()
    private val cache = linkedMapOf<Long, Pair<MarketAppInfo, String>>()

    suspend fun search(keyword: String, page: Int): SearchPage {
        val (entries, hasMore) = searchEntries(keyword, page)
        return SearchPage(entries.map { it.first }, hasMore = hasMore)
    }

    private suspend fun searchEntries(keyword: String, page: Int): Pair<List<Pair<MarketAppInfo, String>>, Boolean> {
        val query = keyword.trim()
        if (query.isBlank() || page != 0) return emptyList<Pair<MarketAppInfo, String>>() to false
        val response = client.get(
            "https://and-api.ghzs.com/v4d3d0/games:search?keyword=${query.encodeURLParameter()}&page_size=$PageSize",
        ) { header(HttpHeaders.UserAgent, UserAgentMobile) }
        if (!response.status.isSuccess()) {
            throw MarketException("光环助手搜索失败：HTTP ${response.status.value}")
        }
        val rows = runCatching { json.parseToJsonElement(response.bodyAsText()) as? JsonArray }.getOrNull()
            ?: throw MarketException("光环助手搜索结果解析失败")
        val entries = rows.mapNotNull { (it as? JsonObject)?.toEntry() }
            .sortedBy { rank(it.first.displayName, query) }
        remember(entries)
        return entries to false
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
        if (url.isBlank()) throw MarketException("光环助手未提供该应用的下载链接")
        return DownloadMeta(
            appId = selected.appId, packageName = selected.packageName,
            displayName = selected.displayName, versionName = selected.versionName,
            versionCode = selected.versionCode, url = url, size = selected.apkSize,
            parts = listOf(DownloadPart(name = "base.apk", type = "base", url = url, size = selected.apkSize, hash = "")),
            installedBaseApkPath = app.installedBaseApkPath, icon = selected.icon,
            changeLog = selected.changeLog, source = AppSource.GHZS,
        )
    }

    private suspend fun resolve(appId: Long, packageName: String): Pair<MarketAppInfo, String> {
        readCache(appId)?.let { return it }
        if (packageName.isNotBlank()) {
            searchEntries(packageName, 0).first
                .firstOrNull { it.first.packageName.equals(packageName, true) }
                ?.let { return it }
        }
        throw MarketException("光环助手未收录该应用")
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
        val name = text("name") ?: return null
        val apk = (this["apk"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val packageName = apk.text("package") ?: return null
        val rawId = text("_id") ?: return null
        val appId = stableAppId(rawId)
        val app = MarketAppInfo(
            appId = appId,
            packageName = packageName,
            displayName = name,
            publisherName = "",
            versionName = apk.text("version").orEmpty().substringBefore('_'),
            versionCode = apk.number("version_code") ?: 0L,
            icon = text("icon").orEmpty(),
            apkSize = parseDisplaySize(apk.text("size").orEmpty()),
            ratingScore = (this["new_star"] as? JsonPrimitive)?.doubleOrNull?.div(2) ?: 0.0,
            changeLog = text("brief").orEmpty(),
            openLink = (this["zone_setting"] as? JsonObject)
                ?.takeIf { it.text("status") == "on" }?.text("link").orEmpty(),
            source = AppSource.GHZS,
            downloadCount = number("download") ?: 0L,
        )
        return app to apk.text("url").orEmpty()
    }

    private fun rank(title: String, query: String): Int {
        val name = title.lowercase()
        val needle = query.lowercase()
        return when {
            name == needle -> 0
            name.contains(needle) -> 1
            else -> 2
        }
    }
}

// 站内 _id 为 ObjectId 字符串，用 63 位 FNV-1a 折叠为稳定的正 Long 键，降低碰撞风险。
private fun stableAppId(rawId: String): Long {
    var hash = -0x340d631b7bdddcdbL
    for (byte in rawId.encodeToByteArray()) {
        hash = hash xor (byte.toLong() and 0xffL)
        hash *= 0x100000001b3L
    }
    return (hash and Long.MAX_VALUE).let { if (it == 0L) 1L else it }
}

private fun parseDisplaySize(raw: String): Long {
    val match = Regex("""([\d.]+)\s*([GMK])""", RegexOption.IGNORE_CASE).find(raw) ?: return 0L
    val value = match.groupValues[1].toDoubleOrNull() ?: return 0L
    val multiplier = when (match.groupValues[2].uppercase()) {
        "G" -> 1024L * 1024 * 1024
        "M" -> 1024L * 1024
        else -> 1024L
    }
    return (value * multiplier).toLong()
}

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.number(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
