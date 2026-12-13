package com.app.market.data.remote.game4399

import com.app.market.data.remote.secondsToMillis
import com.app.market.domain.exception.Game4399DownloadUnavailable
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppComment
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppScreenshot
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.AppVideo
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.ScreenshotOrientation
import com.app.market.domain.model.market.SearchPage
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.utils.io.readFully
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private const val MobileSite = "https://a.4399.cn/mobile"
private const val DetailEndpoint = "https://mapi.yxhapi.com/app/android/v5.1.2/gameDetail-index.html"
private const val BoxReleasePage = "https://app.4399.cn/sem/game/xmtyytfgzh-25.html"
private const val WebsiteOnly = "website_only"
private val BoxRelease = Regex(""""download_url"\s*:\s*"(https://dp\.yxhimg\.com/dp/[^"?]+/4399Game_[^"?]+\.apk)[?"]""")
private val GameCdn = Regex("""https://[a-z0-9-]+\.yxhapk\.com/[^\s]+""")
private val Md5 = Regex("[0-9a-fA-F]{32}")
private val ApkHeader = byteArrayOf(0x50, 0x4b, 3, 4)

internal class Game4399Api(private val client: HttpClient) {
    suspend fun search(keyword: String, page: Int): SearchPage {
        val query = keyword.trim()
        if (query.isEmpty() || page < 0) return SearchPage(emptyList(), false)
        // 移动站只给游戏 ID。lastId 是下一页的页号，传 page 会重复返回首页。
        val result = client.get("$MobileSite/ajax/search-index.html") {
            parameter("key", query)
            parameter("lastId", page + 1)
        }.readObject()
        val list = result["list"] as? JsonArray ?: throw invalidResponse()
        val items = list.mapNotNull { (it as? JsonObject)?.toApp(search = true) }
        return SearchPage(items, list.isNotEmpty() && result.number("lastId") > page + 1L)
    }

    suspend fun appDetail(appId: Long, packageName: String): AppDetail {
        val game = fetchGame(appId, packageName)
        val download = resolveDownload(game)
        val app = game.toApp(blocked = download == null) ?: throw invalidResponse()
        return game.toDetail(app)
    }

    suspend fun downloadMeta(app: MarketAppInfo): DownloadMeta {
        // 搜索项尚无真实包名，详情里的 CDN 地址也有时效，每次从游戏 ID 解析最新包。
        val game = fetchGame(app.appId, app.packageName)
        val part = resolveDownload(game) ?: throw Game4399DownloadUnavailable()
        return DownloadMeta(
            appId = app.appId,
            packageName = game.text("packag"),
            displayName = game.text("appname"),
            versionName = game.text("version"),
            versionCode = game.number("versioncode"),
            url = part.url,
            size = part.size,
            parts = listOf(part),
            icon = game.text("icopath"),
            changeLog = game.text("applog").plainText(),
            source = AppSource.GAME4399,
        )
    }

    private suspend fun fetchGame(id: Long, packageName: String): JsonObject {
        if (id <= 0L) throw MarketException("Missing 4399 game ID")
        val root = client.get(DetailEndpoint) { parameter("id", id) }.readObject()
        val game = root["result"] as? JsonObject ?: throw invalidResponse()
        if (root.number("code") != 100L || game.number("id") != id || game.text("appname").isBlank()) {
            throw invalidResponse()
        }
        if (packageName.isNotBlank() && packageName != searchPackage(id) && packageName != game.text("packag")) {
            throw MarketException("4399 package mismatch")
        }
        return game
    }

    private suspend fun resolveDownload(game: JsonObject): DownloadPart? {
        val size = game.number("size_byte")
        val pkg = game.text("packag")
        if (game.unavailable() || size <= 0 || game.number("versioncode") <= 0 ||
            pkg.isBlank() || pkg.startsWith("4399.init.game.") || game.number("has_ppk") != 0L
        ) return null

        // 网页的 dl_url 是游戏盒安装器，不能用于目标游戏。盒子自身的发行包带渠道信息，
        // 仅在版本和实际大小都一致时使用，且不混用另一渠道的 MD5。
        val box = game.number("id") == 33385L && pkg == "com.m4399.gamecenter"
        return try {
            withTimeoutOrNull(5_000L) {
                val url = if (box) {
                    val page = client.get(BoxReleasePage) { expectSuccess = false }
                    if (!page.status.isSuccess()) return@withTimeoutOrNull null
                    BoxRelease.find(page.bodyAsText())?.groupValues?.get(1)
                        ?.takeIf { "/4399Game_${game.text("version")}." in it }
                } else {
                    game.text("downurl").takeIf(GameCdn::matches)
                } ?: return@withTimeoutOrNull null
                if (!isPublicApk(url, size)) return@withTimeoutOrNull null
                val hash = if (box) "" else game.text("md5_file").takeIf(Md5::matches).orEmpty()
                DownloadPart(name = "", type = "base", url = url, size = size, hash = hash)
            }
        } catch (_: IOException) {
            // CDN 访问失败不影响详情浏览。
            null
        }
    }

    // 部分 CDN 地址仅供游戏盒内访问，直接请求会返回 405 或 HTML。只读四字节并立即关闭响应。
    private suspend fun isPublicApk(url: String, size: Long): Boolean = client.prepareGet(url) {
        expectSuccess = false
        header(HttpHeaders.Range, "bytes=0-3")
    }.execute { response ->
        if (response.status != HttpStatusCode.PartialContent ||
            response.headers[HttpHeaders.ContentRange] != "bytes 0-3/$size"
        ) return@execute false
        val bytes = ByteArray(ApkHeader.size)
        response.bodyAsChannel().readFully(bytes)
        bytes.contentEquals(ApkHeader)
    }
}

private suspend fun HttpResponse.readObject(): JsonObject {
    if (!status.isSuccess()) throw MarketException("4399 HTTP ${status.value}")
    val body = bodyAsText()
    return try {
        Json.parseToJsonElement(body) as? JsonObject ?: throw invalidResponse()
    } catch (e: SerializationException) {
        throw MarketException("Invalid 4399 JSON", e)
    }
}

private fun invalidResponse() = MarketException("Invalid 4399 response")
private fun searchPackage(id: Long) = "com.game4399.app$id"
private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
private fun JsonObject.number(key: String) = text(key).toLongOrNull() ?: 0L
private fun JsonObject.score(key: String) = text(key).toDoubleOrNull() ?: 0.0
private fun JsonObject.objects(key: String) = (get(key) as? JsonArray).orEmpty().asSequence().filterIsInstance<JsonObject>()
private fun JsonObject.unavailable() = number("status") != 1L || number("dl_paid") != 0L ||
    score("dl_price") > 0 || number("force_login") != 0L || text("downurl").isBlank()

private fun JsonObject.toApp(search: Boolean = false, blocked: Boolean = unavailable()): MarketAppInfo? {
    val id = number("id").takeIf { it > 0L } ?: return null
    val name = text(if (search) "title" else "appname").ifBlank { return null }
    val rating = (get("comment") as? JsonObject)?.score("score") ?: score("star")
    return MarketAppInfo(
        appId = id,
        packageName = text("packag").ifBlank { searchPackage(id) },
        displayName = name,
        publisherName = (get("dev") as? JsonObject)?.text("name").orEmpty().ifBlank { text("beian_organizer") },
        versionName = text("version"),
        versionCode = number("versioncode"),
        icon = text(if (search) "avatar" else "icopath"),
        apkSize = if (search) displayBytes(text("size")) else number("size_byte"),
        ratingScore = (rating / 2.0).coerceIn(0.0, 5.0),
        changeLog = text(if (search) "desc" else "applog").plainText(),
        openLink = "$MobileSite/$id.html",
        source = AppSource.GAME4399,
        category = text(if (search) "type" else "kind_name"),
        downloadCount = number("downnum"),
        downloadBlockReason = if (blocked) WebsiteOnly else "",
    )
}

private fun JsonObject.toDetail(app: MarketAppInfo): AppDetail {
    val comment = get("comment") as? JsonObject
    return AppDetail(
        app = app,
        brief = text("review").plainText(),
        introduction = text("appinfo").plainText(),
        changeLog = app.changeLog,
        category = app.category,
        ageClassification = text("age_level_title"),
        downloadCount = app.downloadCount,
        registrationNum = text("beian_number"),
        updateTime = number("dateline").secondsToMillis(),
        privacyUrl = (get("privacy_policy") as? JsonObject)?.text("url").orEmpty(),
        screenshots = objects("screens").mapNotNull {
            val url = it.text("url").ifBlank { return@mapNotNull null }
            AppScreenshot(url, orientation(it.text("dimension").ifBlank { url }))
        }.toList(),
        videos = objects("videos").mapNotNull {
            val url = it.text("url").ifBlank { return@mapNotNull null }
            val secureUrl = if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url
            AppVideo(secureUrl, it.text("img"), orientation(url), it.text("title"))
        }.toList(),
        commentCount = comment?.number("num") ?: 0L,
        comments = comment?.objects("data")?.mapNotNull {
            val content = it.text("content").plainText().ifBlank { return@mapNotNull null }
            AppComment(it.text("nick"), content, it.score("score").coerceIn(0.0, 5.0))
        }?.toList().orEmpty(),
        sameDeveloperApps = objects("same_manufacturer").mapNotNull { it.toApp() }.toList(),
        declaredPermissions = objects("apk_permission").map { it.text("title") }.filter { it.isNotEmpty() }.toList(),
    )
}

private val Dimensions = Regex("""(\d{2,5})x(\d{2,5})""")
private fun orientation(value: String): ScreenshotOrientation {
    val match = Dimensions.find(value) ?: return ScreenshotOrientation.PORTRAIT
    return if (match.groupValues[1].toInt() > match.groupValues[2].toInt()) {
        ScreenshotOrientation.LANDSCAPE
    } else ScreenshotOrientation.PORTRAIT
}

private fun displayBytes(value: String): Long {
    val scale = when (value.lastOrNull()) {
        'G' -> 1024L * 1024 * 1024
        'M' -> 1024L * 1024
        'K' -> 1024L
        else -> return 0L
    }
    return ((value.dropLast(1).toDoubleOrNull() ?: 0.0) * scale).toLong()
}

private val BreakTag = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
private val HtmlTag = Regex("<[^>]+>")
private fun String.plainText() = replace(BreakTag, "\n").replace(HtmlTag, "")
    .replace("&nbsp;", " ").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")
    .replace("&amp;", "&").trim()
