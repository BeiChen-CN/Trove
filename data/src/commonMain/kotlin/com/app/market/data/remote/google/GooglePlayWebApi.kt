package com.app.market.data.remote.google

import com.app.market.data.remote.fdroid.fdroidStableId
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess

/** Google Play 公开网页只用于搜索和详情，不提供安装包下载协议。 */
internal class GooglePlayWebApi(private val client: HttpClient) {
    suspend fun search(keyword: String, page: Int): SearchPage {
        if (keyword.isBlank() || page != 0) return SearchPage(emptyList(), false)
        val response = client.get("https://play.google.com/store/search") {
            header(HttpHeaders.UserAgent, GOOGLE_PLAY_USER_AGENT)
            parameter("q", keyword.trim())
            parameter("c", "apps")
            parameter("hl", "en")
            parameter("gl", "US")
        }
        if (!response.status.isSuccess()) throw MarketException("Google Play search HTTP ${response.status.value}")
        return parseGoogleSearch(response.bodyAsText())
    }

    suspend fun detail(packageName: String): AppDetail {
        if (!GOOGLE_PLAY_PACKAGE.matches(packageName)) throw MarketException("Invalid Google Play package name")
        val response = client.get("https://play.google.com/store/apps/details") {
            header(HttpHeaders.UserAgent, GOOGLE_PLAY_USER_AGENT)
            parameter("id", packageName)
            parameter("hl", "en")
            parameter("gl", "US")
        }
        if (!response.status.isSuccess()) throw MarketException("Google Play details HTTP ${response.status.value}")
        return parseGoogleDetail(response.bodyAsText(), packageName)
    }
}

internal const val GOOGLE_PLAY_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0 Safari/537.36"
internal val GOOGLE_PLAY_PACKAGE = Regex("""[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+""")
private val ANCHOR = Regex("""<a\b([^>]*)>([\s\S]*?)</a\s*>""", RegexOption.IGNORE_CASE)
private val TITLE = Regex("""<span\b[^>]*class=["'][^"']*\bDdYX5\b[^"']*["'][^>]*>([^<]*)</span\s*>""", RegexOption.IGNORE_CASE)
private val META = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
private val ATTRIBUTE = Regex("""([A-Za-z_:][-A-Za-z0-9_:.]*)\s*=\s*["']([^"']*)["']""")

private fun attributes(tag: String): Map<String, String> = ATTRIBUTE.findAll(tag)
    .associate { it.groupValues[1].lowercase() to decode(it.groupValues[2]) }

private fun decode(s: String): String = s.replace("&quot;", "\"").replace("&#39;", "'")
    .replace("&#x27;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

internal fun googlePlayListing(
    packageName: String,
    title: String,
    icon: String = "",
    publisher: String = "",
    rating: Double = 0.0,
): MarketAppInfo = MarketAppInfo(
    appId = fdroidStableId("google:$packageName"), packageName = packageName, displayName = title,
    publisherName = publisher, versionName = "", versionCode = 0L, icon = icon, apkSize = 0L,
    ratingScore = rating, source = AppSource.GOOGLE,
    openLink = "https://play.google.com/store/apps/details?id=$packageName",
)

internal fun parseGoogleSearch(html: String): SearchPage {
    val apps = ANCHOR.findAll(html).mapNotNull { match ->
        val attr = attributes(match.groupValues[1])
        val href = attr["href"] ?: return@mapNotNull null
        if (!href.startsWith("/store/apps/details?")) return@mapNotNull null
        val packageName = Regex("(?:[?&])id=([^&#]+)").find(href)?.groupValues?.get(1) ?: return@mapNotNull null
        val title = attr["aria-label"]?.trim().orEmpty().ifBlank {
            TITLE.find(match.groupValues[2])?.groupValues?.get(1)?.let(::decode)?.trim().orEmpty()
        }
        if (!GOOGLE_PLAY_PACKAGE.matches(packageName) || title.isBlank()) return@mapNotNull null
        googlePlayListing(packageName, title)
    }.distinctBy { it.packageName }.toList()
    // 页面结构变化、验证码和空结果无法可靠区分时显示错误，避免误报无结果。
    if (apps.isEmpty()) throw MarketException("Google Play search response has no recognised results")
    return SearchPage(apps, false)
}

internal fun parseGoogleDetail(html: String, packageName: String): AppDetail {
    val meta = META.findAll(html).map { attributes(it.value) }.mapNotNull { a ->
        val key = a["property"] ?: return@mapNotNull null
        key to (a["content"] ?: return@mapNotNull null)
    }.toMap()
    val canonical = meta["og:url"].orEmpty()
    val actual = Regex("(?:[?&])id=([^&#]+)").find(canonical)?.groupValues?.get(1)
    if (actual != packageName || !canonical.startsWith("https://play.google.com/store/apps/details?"))
        throw MarketException("Google Play detail identity mismatch")
    val title = meta["og:title"]?.removeSuffix(" - Apps on Google Play")?.trim().orEmpty()
    if (title.isBlank()) throw MarketException("Google Play detail response is not recognised")
    val description = meta["og:description"].orEmpty()
    val icon = meta["og:image"].orEmpty().takeIf { it.startsWith("https://play-lh.googleusercontent.com/") }.orEmpty()
    return AppDetail(googlePlayListing(packageName, title, icon), description, description, "", "", "", 0L, "", privacyUrl = "", screenshots = emptyList(), comments = emptyList(), sameDeveloperApps = emptyList())
}
