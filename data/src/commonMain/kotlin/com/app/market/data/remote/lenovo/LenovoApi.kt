package com.app.market.data.remote.lenovo

import com.app.market.data.remote.checkManualUpdateByPackage
import com.app.market.data.remote.checkUpdatesByPackage
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateResult
import com.app.market.domain.repository.InstalledPackagesRepository
import io.ktor.client.HttpClient
import io.ktor.client.plugins.retry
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

private const val CacheCapacity = 256
private const val UserAgentMobile =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

/**
 * 联想应用商店匿名只读接入：搜索 JSON 无签名无登录，一次返回约 45 条、无分页；
 * 广告条目带 advertCode，不存在词回热门填充且无标记，均须过滤。
 * 详情页按包名服务端渲染，含版本与大小，可逐包查更新；
 * 下载入口按包名 302 到签名直链，现取现用。
 */
internal class LenovoApi(
    private val client: HttpClient,
    private val installedPackages: InstalledPackagesRepository,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheMutex = Mutex()
    private val cache = linkedMapOf<Long, MarketAppInfo>()

    suspend fun search(keyword: String, page: Int): SearchPage {
        val query = keyword.trim()
        if (query.isBlank() || page > 0) return SearchPage(emptyList(), hasMore = false)
        val response = client.get(
            "https://3g.lenovomm.com/redsea/api/search/result/get" +
                "?k=${query.encodeURLParameter()}&si=0&cnt=5&from=search",
        ) {
            header(HttpHeaders.UserAgent, UserAgentMobile)
        }
        if (!response.status.isSuccess()) {
            throw MarketException("联想应用商店搜索失败：HTTP ${response.status.value}")
        }
        val root = runCatching { json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
            ?: throw MarketException("联想应用商店搜索结果解析失败")
        val docs = (root["result"] as? JsonObject)?.get("docs") as? JsonArray
            ?: throw MarketException("联想应用商店搜索结果解析失败")
        val needle = query.lowercase()
        val entries = docs.mapNotNull { (it as? JsonObject)?.toEntry(needle) }
            .distinctBy { it.packageName.lowercase() }
            .sortedBy { rank(it, needle) }
        remember(entries)
        return SearchPage(entries, hasMore = false)
    }

    suspend fun detail(appId: Long, packageName: String): AppDetail {
        val cached = readCache(appId)
        val app = when {
            cached != null && (packageName.isBlank() || cached.packageName.equals(packageName, true)) -> cached
            packageName.isNotBlank() -> latestFor(packageName)?.copy(appId = appId.takeIf { it > 0L } ?: 0L)
                ?: throw MarketException("联想应用商店未收录该应用")
            cached != null -> cached
            else -> throw MarketException("联想应用商店未收录该应用")
        }
        return AppDetail(
            app = app, brief = app.changeLog, introduction = app.changeLog,
            changeLog = app.changeLog, category = app.category, ageClassification = "",
            downloadCount = app.downloadCount, registrationNum = "", privacyUrl = "",
            screenshots = emptyList(), comments = emptyList(), sameDeveloperApps = emptyList(),
        )
    }

    suspend fun downloadMeta(app: MarketAppInfo): DownloadMeta {
        val selected = resolve(app)
        val url = downloadUrl(selected.packageName)
        return DownloadMeta(
            appId = selected.appId, packageName = selected.packageName,
            displayName = selected.displayName, versionName = selected.versionName,
            versionCode = selected.versionCode, url = url, size = selected.apkSize,
            parts = listOf(DownloadPart(name = "base.apk", type = "base", url = url, size = selected.apkSize, hash = "")),
            installedBaseApkPath = app.installedBaseApkPath, icon = selected.icon,
            changeLog = selected.changeLog, source = AppSource.LENOVO,
        )
    }

    suspend fun checkUpdates(): List<MarketAppInfo> =
        checkUpdatesByPackage(installedPackages, ::latestFor)

    suspend fun checkManualUpdate(request: ManualUpdateRequest): ManualUpdateResult =
        checkManualUpdateByPackage(request, ::latestFor)

    /** 详情页不存在包实测返回空体 500，据此判定未收录；关闭对 500 的重试避免拖垮检查更新。 */
    private suspend fun latestFor(packageName: String): MarketAppInfo? {
        if (packageName.isBlank()) return null
        val response = client.get("https://3g.lenovomm.com/redsea/${packageName.encodeURLParameter()}") {
            header(HttpHeaders.UserAgent, UserAgentMobile)
            retry {
                maxRetries = 2
                retryIf { _, res -> res.status.value in 502..504 }
                retryOnException(retryOnTimeout = true)
                exponentialDelay(base = 2.0, maxDelayMs = 4_000)
            }
        }
        if (response.status.value == 500 || response.status.value == 404) return null
        if (!response.status.isSuccess()) {
            throw MarketException("联想应用商店详情失败：HTTP ${response.status.value}")
        }
        val html = response.bodyAsText()
        val versionCode = DetailVersionCode.find(html)?.groupValues?.get(1)?.toLongOrNull()
            ?: return null
        val name = DetailName.find(html)?.groupValues?.get(1)?.trim().orEmpty()
        if (name.isEmpty()) return null
        return MarketAppInfo(
            appId = 0L,
            packageName = packageName,
            displayName = name,
            publisherName = "",
            versionName = DetailVersionName.find(html)?.groupValues?.get(1)?.trim()?.let(::decodeHtmlEntities).orEmpty(),
            versionCode = versionCode,
            icon = DetailIcon.find(html)?.groupValues?.get(1).orEmpty().upgradeHttps(),
            apkSize = DetailSize.find(html)?.groupValues?.get(1)?.toLongOrNull() ?: 0L,
            ratingScore = 0.0,
            openLink = "https://3g.lenovomm.com/redsea/$packageName",
            source = AppSource.LENOVO,
        )
    }

    private suspend fun resolve(app: MarketAppInfo): MarketAppInfo {
        readCache(app.appId)?.let {
            if (app.packageName.isBlank() || it.packageName.equals(app.packageName, true)) return it
        }
        if (app.packageName.isNotBlank()) {
            latestFor(app.packageName)?.let {
                return it.copy(appId = app.appId.takeIf { id -> id > 0L } ?: it.appId)
            }
        }
        throw MarketException("联想应用商店未收录该应用")
    }

    private suspend fun readCache(appId: Long): MarketAppInfo? = cacheMutex.withLock {
        val entry = cache.remove(appId) ?: return@withLock null
        cache[appId] = entry
        entry
    }

    private suspend fun remember(entries: List<MarketAppInfo>) = cacheMutex.withLock {
        for (entry in entries) {
            cache.remove(entry.appId)
            cache[entry.appId] = entry
        }
        while (cache.size > CacheCapacity) {
            cache.remove(cache.keys.first())
        }
    }

    private fun JsonObject.toEntry(needle: String): MarketAppInfo? {
        if (isAdvert()) return null
        val name = text("appname") ?: return null
        val packageName = text("apppack") ?: return null
        // 不存在词的热门填充与名称无关，按名称相关性过滤；包名精确命中保留
        if (!name.lowercase().contains(needle) && !packageName.equals(needle, true)) return null
        return MarketAppInfo(
            appId = number("appid") ?: return null,
            packageName = packageName,
            displayName = name,
            publisherName = "",
            versionName = text("appversion").orEmpty(),
            versionCode = number("appversioncode") ?: 0L,
            icon = text("iconaddr").orEmpty().upgradeHttps(),
            apkSize = number("db_apksize") ?: 0L,
            ratingScore = (this["star"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            changeLog = text("humanDesc").orEmpty(),
            openLink = "https://3g.lenovomm.com/redsea/$packageName",
            source = AppSource.LENOVO,
            category = text("typeName").orEmpty(),
            downloadCount = parseDownloadCount(text("downCount")),
        )
    }

    private fun JsonObject.isAdvert(): Boolean {
        val advert = this["advertCode"] as? JsonPrimitive ?: return false
        advert.booleanOrNull?.let { return it }
        advert.longOrNull?.let { return it != 0L }
        val content = advert.contentOrNull?.trim() ?: return false
        return content.isNotEmpty() && content != "0" && !content.equals("false", ignoreCase = true)
    }

    private fun rank(app: MarketAppInfo, needle: String): Int {
        val name = app.displayName.lowercase()
        return when {
            app.packageName.equals(needle, true) -> 0
            name == needle -> 1
            name.startsWith("$needle（") || name.startsWith("$needle(") -> 2
            name.startsWith(needle) -> 3
            name.contains(needle) -> 4
            else -> 5
        }
    }

    private companion object {
        val DetailVersionCode = Regex("""dlvc=(\d+)""")
        val DetailSize = Regex("""dlsize=(\d+)""")
        val DetailName = Regex("""dlname=([^&"']+)""")
        val DetailIcon = Regex("""dlicon=(https?://[^&"']+)""")
        val DetailVersionName = Regex("""当前版本：</span>\s*<span class="text">\s*([^<]+?)\s*</span>""")
    }
}

private fun downloadUrl(packageName: String): String =
    "https://3g.lenovomm.com/w3g/yydownload/${packageName.encodeURLParameter()}/17071"

// 图标域名支持 HTTPS，升级协议避免在 Android 9+ 上被明文流量策略拦截。
private fun String.upgradeHttps(): String =
    if (startsWith("http://", ignoreCase = true)) "https://" + substring("http://".length) else this

/** 下载量形如「3亿次安装」「2420万次安装」，解析失败返回 0。 */
private fun parseDownloadCount(raw: String?): Long {
    val match = Regex("""([\d.]+)\s*(亿|万)?""").find(raw.orEmpty()) ?: return 0L
    val value = match.groupValues[1].toDoubleOrNull() ?: return 0L
    val factor = when (match.groupValues[2]) {
        "亿" -> 100_000_000.0
        "万" -> 10_000.0
        else -> 1.0
    }
    return (value * factor).toLong()
}

private fun decodeHtmlEntities(value: String): String {
    val named = value
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
    return NumericHtmlEntity.replace(named) { match ->
        val code = match.groupValues[2].toIntOrNull(if (match.groupValues[1].isEmpty()) 10 else 16)
        code?.takeIf { it in 0..0x10FFFF }?.let {
            if (it <= 0xFFFF) it.toChar().toString()
            else {
                val adjusted = it - 0x10000
                charArrayOf(((adjusted ushr 10) + 0xD800).toChar(), ((adjusted and 0x3FF) + 0xDC00).toChar()).concatToString()
            }
        } ?: match.value
    }
}

private val NumericHtmlEntity = Regex("&#(x?)([0-9A-Fa-f]+);")

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.number(key: String): Long? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return primitive.longOrNull ?: primitive.contentOrNull?.toLongOrNull()
}
