package com.app.market.data.remote.nubia

import com.app.market.data.platform.md5
import com.app.market.data.remote.checkManualUpdateByPackage
import com.app.market.data.remote.checkUpdatesByPackage
import com.app.market.data.remote.urlEncodeParameters
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppScreenshot
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.ScreenshotOrientation
import com.app.market.domain.model.market.SearchPage
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateResult
import com.app.market.domain.repository.InstalledPackagesRepository
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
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
import kotlin.time.Clock

private const val CacheCapacity = 256
private const val ServerPageSize = 9
private const val SignSalt = "GjWj8pc4bYq19NDkQ86fd6MtlW650Tki"
private const val UserAgentMobile =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

/**
 * 努比亚应用中心匿名只读接入：表单 MD5 签名，无登录；与中兴共用同一商店后端。
 * 搜索固定每页 9 条，广告位以 AdSoft / IsAd 标记，须过滤；
 * 另有按包名查询接口，字段含版本号与下载直链，可逐包查更新。
 */
internal class NubiaApi(
    private val client: HttpClient,
    private val installedPackages: InstalledPackagesRepository,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheMutex = Mutex()
    private val cache = linkedMapOf<Long, NubiaEntry>()

    suspend fun search(keyword: String, page: Int): SearchPage {
        val query = keyword.trim()
        if (query.isBlank()) return SearchPage(emptyList(), hasMore = false)
        val safePage = page.coerceAtLeast(0)
        val root = post(
            "/search/Search/GetMultiSearchList",
            mapOf(
                "Keyword" to query,
                "PageNo" to (safePage + 1).toString(),
                "PageSize" to "20",
                "Imei" to "",
                "Oaid" to "",
                "Vaid" to "",
            ),
        )
        val rows = root["Data"] as? JsonArray
            ?: throw MarketException("努比亚应用中心搜索结果解析失败")
        val needle = query.lowercase()
        val entries = rows.mapNotNull { row ->
            val entry = row as? JsonObject ?: return@mapNotNull null
            val resource = entry["Resource"] as? JsonObject ?: return@mapNotNull null
            resource.toEntry(entry.number("ResourceId"))
        }.distinctBy { it.app.packageName.lowercase() }
            .sortedBy { rank(it.app, needle) }
        remember(entries)
        val total = root.number("Total") ?: rows.size.toLong()
        // 努比亚服务端忽略 PageSize、固定按 9 条分页；用「满页且未达 Total」判定下一页，避免尾页变短时误判。
        val effectivePageSize = maxOf(ServerPageSize, rows.size)
        val hasMore = rows.size >= ServerPageSize && (safePage + 1L) * effectivePageSize < total
        return SearchPage(entries.map { it.app }, hasMore = hasMore)
    }

    suspend fun detail(appId: Long, packageName: String): AppDetail {
        val found = when {
            packageName.isNotBlank() -> detailFor(packageName)
            else -> readCache(appId)?.let { entry ->
                NubiaDetail(app = entry.app, downloadUrl = entry.downloadUrl, hash = entry.hash,
                    introduction = entry.app.changeLog, screenshots = emptyList(), ageClassification = "")
            }
        } ?: throw MarketException("努比亚应用中心未收录该应用")
        val app = if (appId > 0L) found.app.copy(appId = appId) else found.app
        return AppDetail(
            app = app, brief = app.changeLog, introduction = found.introduction,
            changeLog = app.changeLog, category = app.category,
            ageClassification = found.ageClassification,
            downloadCount = app.downloadCount, registrationNum = "", privacyUrl = "",
            screenshots = found.screenshots, comments = emptyList(), sameDeveloperApps = emptyList(),
        )
    }

    suspend fun downloadMeta(app: MarketAppInfo): DownloadMeta {
        val entry = resolve(app)
        val selected = entry.app
        val url = entry.downloadUrl
        if (url.isBlank()) throw MarketException("努比亚应用中心未提供该应用的下载链接")
        return DownloadMeta(
            appId = selected.appId, packageName = selected.packageName,
            displayName = selected.displayName, versionName = selected.versionName,
            versionCode = selected.versionCode, url = url, size = selected.apkSize,
            parts = listOf(DownloadPart(name = "base.apk", type = "base", url = url, size = selected.apkSize, hash = entry.hash)),
            installedBaseApkPath = app.installedBaseApkPath, icon = selected.icon,
            changeLog = selected.changeLog, source = AppSource.NUBIA,
        )
    }

    suspend fun checkUpdates(): List<MarketAppInfo> =
        checkUpdatesByPackage(installedPackages) { detailFor(it)?.app }

    suspend fun checkManualUpdate(request: ManualUpdateRequest): ManualUpdateResult =
        checkManualUpdateByPackage(request) { detailFor(it)?.app }

    private suspend fun resolve(app: MarketAppInfo): NubiaEntry {
        readCache(app.appId)?.let {
            if (app.packageName.isBlank() || it.app.packageName.equals(app.packageName, true)) return it
        }
        if (app.packageName.isNotBlank()) {
            detailFor(app.packageName)?.let { found ->
                val selected = if (app.appId > 0L) found.app.copy(appId = app.appId) else found.app
                return NubiaEntry(selected, found.downloadUrl, found.hash)
            }
        }
        throw MarketException("努比亚应用中心未收录该应用")
    }

    /** 按包名查询；未收录时 Data 为 null。 */
    private suspend fun detailFor(packageName: String): NubiaDetail? {
        if (packageName.isBlank()) return null
        val root = post("/api/Soft/GetSoftByPackageName", mapOf("PackageName" to packageName))
        val data = root["Data"] as? JsonObject ?: return null
        val entry = data.toEntry(data.number("SoftId") ?: data.number("Id")) ?: return null
        val app = entry.app
        if (!app.packageName.equals(packageName, true)) return null
        val softItem = data["SoftItem"] as? JsonObject
        val screenshots = (softItem?.get("Screenshots") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            ?.map { AppScreenshot(url = it.upgradeHttps(), orientation = ScreenshotOrientation.PORTRAIT) }
            .orEmpty()
        return NubiaDetail(
            app = app,
            downloadUrl = entry.downloadUrl,
            hash = entry.hash,
            introduction = data.text("Description").orEmpty(),
            screenshots = screenshots,
            ageClassification = data.text("AgeGradeDesc").orEmpty(),
        )
    }

    private suspend fun post(path: String, params: Map<String, String>): JsonObject {
        val signed = params + ("Time" to (Clock.System.now().toEpochMilliseconds() / 1000).toString())
        val sign = md5(
            (signed.entries.sortedBy { it.key }.joinToString("") { "${it.key}=${it.value}" } + SignSalt)
                .encodeToByteArray(),
        ).joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
        val response = client.post("https://appstore.nubia.com$path") {
            header(HttpHeaders.UserAgent, UserAgentMobile)
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(urlEncodeParameters(signed + ("Sign" to sign)))
        }
        if (!response.status.isSuccess()) {
            throw MarketException("努比亚应用中心请求失败：HTTP ${response.status.value}")
        }
        val root = runCatching { json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
            ?: throw MarketException("努比亚应用中心结果解析失败")
        if (root.number("StateCode") != 1L) {
            throw MarketException("努比亚应用中心结果解析失败")
        }
        return root
    }

    private suspend fun readCache(appId: Long): NubiaEntry? = cacheMutex.withLock {
        val entry = cache.remove(appId) ?: return@withLock null
        cache[appId] = entry
        entry
    }

    private suspend fun remember(entries: List<NubiaEntry>) = cacheMutex.withLock {
        for (entry in entries) {
            cache.remove(entry.app.appId)
            cache[entry.app.appId] = entry
        }
        while (cache.size > CacheCapacity) {
            cache.remove(cache.keys.first())
        }
    }

    private fun JsonObject.toEntry(resourceId: Long?): NubiaEntry? {
        if (flag("AdSoft")) return null
        val softItem = this["SoftItem"] as? JsonObject ?: return null
        if (softItem.flag("IsAd")) return null
        val packageName = text("PackageName") ?: return null
        val name = text("SoftName") ?: return null
        val download = softItem["DownloadUrl"] as? JsonObject
        val url = (download?.text("FullFileUrl") ?: download?.text("FileUrl") ?: softItem.text("FileUrl"))
            .orEmpty().upgradeHttps()
        val size = download?.number("FileSize") ?: softItem.number("FileSize") ?: 0L
        if (url.isBlank() || size <= 0L) return null
        val icon = (softItem["Icon"] as? JsonObject)?.let { it.text("Px78") ?: it.text("Px48") }
            .orEmpty().upgradeHttps()
        val developer = (this["Developer"] as? JsonObject)?.text("DeveloperName").orEmpty()
        val app = MarketAppInfo(
            appId = resourceId ?: softItem.number("SoftId") ?: return null,
            packageName = packageName,
            displayName = name,
            publisherName = developer,
            versionName = softItem.text("VersionName").orEmpty(),
            versionCode = softItem.number("VersionCode") ?: 0L,
            icon = icon,
            apkSize = size,
            ratingScore = (this["RealStars"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            changeLog = softItem.text("UpdateDescription") ?: text("OneWord").orEmpty(),
            source = AppSource.NUBIA,
            category = (this["Category"] as? JsonObject)?.text("Name").orEmpty(),
            downloadCount = number("RealDownloadNumber") ?: 0L,
        )
        val hash = (download?.text("FileMd5") ?: softItem.text("FileMd5"))
            ?.takeIf { it.matches(Md5Pattern) }.orEmpty()
        return NubiaEntry(app, url, hash)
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

    private data class NubiaEntry(
        val app: MarketAppInfo,
        val downloadUrl: String,
        val hash: String,
    )

    private data class NubiaDetail(
        val app: MarketAppInfo,
        val downloadUrl: String = "",
        val hash: String = "",
        val introduction: String,
        val screenshots: List<AppScreenshot>,
        val ageClassification: String,
    )

    private companion object {
        val Md5Pattern = Regex("[0-9a-fA-F]{32}")
    }
}

// 图标与下载域名支持 HTTPS，升级协议避免在 Android 9+ 上被明文流量策略拦截。
private fun String.upgradeHttps(): String =
    if (startsWith("http://", ignoreCase = true)) "https://" + substring("http://".length) else this

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.number(key: String): Long? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return primitive.longOrNull ?: primitive.contentOrNull?.toLongOrNull()
}

private fun JsonObject.flag(key: String): Boolean {
    val primitive = this[key] as? JsonPrimitive ?: return false
    return primitive.booleanOrNull == true || (primitive.longOrNull ?: 0L) != 0L
}
