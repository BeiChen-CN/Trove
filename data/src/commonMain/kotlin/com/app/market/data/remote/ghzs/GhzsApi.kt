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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

private const val PageSize = 20
private const val UserAgentMobile =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

/** 光环助手匿名只读接入：公开搜索 JSON，下载直链在响应内，无签名无登录。 */
internal class GhzsApi(private val client: HttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = mutableMapOf<Long, Pair<MarketAppInfo, String>>()

    suspend fun search(keyword: String, page: Int): SearchPage {
        val query = keyword.trim()
        if (query.isBlank() || page > 0) return SearchPage(emptyList(), hasMore = false)
        val response = client.get(
            "https://and-api.ghzs.com/v4d3d0/games:search?keyword=${query.encodeURLParameter()}&page_size=$PageSize",
        ) { header(HttpHeaders.UserAgent, UserAgentMobile) }
        if (!response.status.isSuccess()) {
            throw MarketException("光环助手搜索失败：HTTP ${response.status.value}")
        }
        val rows = runCatching { json.parseToJsonElement(response.bodyAsText()).jsonArray }.getOrNull()
            ?: throw MarketException("光环助手搜索结果解析失败")
        val items = rows.mapNotNull { (it as? JsonObject)?.toMarketApp() }
            .sortedBy { rank(it.displayName, query) }
        return SearchPage(items, hasMore = false)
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
        cache[appId]?.let { return it }
        if (packageName.isNotBlank()) {
            search(packageName, 0).items.firstOrNull { it.packageName.equals(packageName, true) }
                ?.let { return cache.getValue(it.appId) }
        }
        throw MarketException("光环助手未收录该应用")
    }

    private fun JsonObject.toMarketApp(): MarketAppInfo? {
        val name = text("name") ?: return null
        val apk = this["apk"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val packageName = apk.text("package") ?: return null
        // 站内 id 为 ObjectId 字符串，折叠为稳定的 Long 键供详情/下载回查。
        val appId = text("_id")?.hashCode()?.toLong()?.let { if (it < 0) -it else it } ?: return null
        val app = MarketAppInfo(
            appId = appId,
            packageName = packageName,
            displayName = name,
            publisherName = "",
            versionName = apk.text("version").orEmpty().substringBefore('_'),
            versionCode = apk.number("version_code") ?: 0L,
            icon = text("icon").orEmpty(),
            apkSize = parseDisplaySize(apk.text("size").orEmpty()),
            ratingScore = this["new_star"]?.jsonPrimitive?.doubleOrNull?.div(2) ?: 0.0,
            changeLog = text("brief").orEmpty(),
            openLink = (this["zone_setting"] as? JsonObject)
                ?.takeIf { it.text("status") == "on" }?.text("link").orEmpty(),
            source = AppSource.GHZS,
            downloadCount = number("download") ?: 0L,
        )
        cache[appId] = app to apk.text("url").orEmpty()
        return app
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
    this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.number(key: String): Long? = this[key]?.jsonPrimitive?.longOrNull
