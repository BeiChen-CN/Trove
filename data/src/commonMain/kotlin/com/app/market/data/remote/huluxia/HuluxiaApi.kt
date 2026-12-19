package com.app.market.data.remote.huluxia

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
import kotlinx.serialization.json.longOrNull

private const val PageSize = 20
private const val CacheCapacity = 256
private const val UserAgentMobile =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

/**
 * 葫芦侠匿名只读接入：搜索响应直接携带下载直链，无需签名或登录。
 *
 * 选链优先 `localurl` 的未混淆 .apk；镜像中的 .rpk 是真 APK 前 8192 字节经
 * XOR（重复密钥 00 00 BA FC）混淆的版本，不能直接安装；部分条目仅提供 .zip。
 * 下载管线没有字节变换钩子，因此仅有非 .apk 时不下发坏链，改为明确报错。
 */
internal class HuluxiaApi(private val client: HttpClient) {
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
        val start = page.coerceAtLeast(0) * PageSize
        val response = client.get(
            "http://search.huluxia.com/game/search/ANDROID/4.1.5?start=$start&count=$PageSize" +
                "&keyword=${query.encodeURLParameter()}",
        ) { header(HttpHeaders.UserAgent, UserAgentMobile) }
        if (!response.status.isSuccess()) {
            throw MarketException("葫芦侠搜索失败：HTTP ${response.status.value}")
        }
        val root = runCatching { json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
            ?: throw MarketException("葫芦侠搜索结果解析失败")
        val rows = root["gameapps"] as? JsonArray ?: throw MarketException("葫芦侠搜索结果解析失败")
        val entries = rows.mapNotNull { (it as? JsonObject)?.toEntry() }
        remember(entries)
        return entries to (rows.size >= PageSize)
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
        if (url.isBlank()) throw MarketException("葫芦侠未提供可直接安装的 APK（可能为混淆的 .rpk 或非 APK 压缩包）")
        return DownloadMeta(
            appId = selected.appId, packageName = selected.packageName,
            displayName = selected.displayName, versionName = selected.versionName,
            versionCode = selected.versionCode, url = url, size = selected.apkSize,
            parts = listOf(DownloadPart(name = "base.apk", type = "base", url = url, size = selected.apkSize, hash = "")),
            installedBaseApkPath = app.installedBaseApkPath, icon = selected.icon,
            changeLog = selected.changeLog, source = AppSource.HULUXIA,
        )
    }

    private suspend fun resolve(appId: Long, packageName: String): Pair<MarketAppInfo, String> {
        readCache(appId)?.let { return it }
        if (packageName.isNotBlank()) {
            searchEntries(packageName, 0).first
                .firstOrNull { it.first.packageName.equals(packageName, true) }
                ?.let { return it }
        }
        throw MarketException("葫芦侠未收录该应用")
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
        val title = text("apptitle") ?: return null
        val appId = number("appid") ?: return null
        val app = MarketAppInfo(
            appId = appId,
            packageName = text("packname").orEmpty(),
            displayName = title,
            publisherName = text("username").orEmpty(),
            versionName = text("appversion").orEmpty(),
            versionCode = number("versionCode") ?: 0L,
            icon = text("applogo").orEmpty().upgradeIconHttps(),
            apkSize = number("pageSize") ?: 0L,
            ratingScore = 0.0,
            changeLog = text("shortdesc").orEmpty().ifBlank { text("appdesc").orEmpty() },
            openLink = text("shareurl").orEmpty(),
            source = AppSource.HULUXIA,
            category = text("categoryname").orEmpty(),
        )
        return app to downloadUrl()
    }

    private fun JsonObject.downloadUrl(): String {
        val local = (this["localurl"] as? JsonObject)?.text("url").orEmpty()
        if (local.isNotBlank() && local.isApk()) return local.swapTencentCdn()
        val mirrors = (this["cdnUrls3"] as? JsonObject)?.values
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.filter { it.startsWith("http") }
            .orEmpty()
        return mirrors.firstOrNull { it.isApk() && !it.contains("cdn.tencent.") }?.swapTencentCdn()
            ?: mirrors.firstOrNull { it.isApk() }?.swapTencentCdn()
            ?: ""
    }
}

private fun String.isApk(): Boolean = substringBefore('?').endsWith(".apk", ignoreCase = true)

// tencent CDN 境外可能拦截，同路径换 junshu 镜像可达。
private fun String.swapTencentCdn(): String =
    replace("://cdn.tencent.huluxia.com/", "://cdn.junshu.huluxia.com/")

// 图片 CDN 支持 HTTPS，避免不必要的明文请求。
private fun String.upgradeIconHttps(): String =
    if (startsWith("http://cdn.u1.huluxia.com/", ignoreCase = true)) {
        "https://" + substring("http://".length)
    } else this

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.number(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
