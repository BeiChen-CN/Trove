package com.app.market.data.remote.apkpure

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppScreenshot
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.ScreenshotOrientation
import com.app.market.domain.model.market.SearchPage
import io.ktor.http.URLParserException
import io.ktor.http.Url
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

internal const val APKPURE_ORIGIN = "https://apkpure.com"
internal const val APKPURE_UNVERIFIED_DOWNLOAD =
    "APKPure did not verify a standalone APK download. Open the official listing."
private const val UNSUPPORTED_FORMAT = "APKPure bundle downloads are unsupported. Open the official listing."

internal data class ApkPureListing(val url: String, val packageName: String)

internal fun isApkPurePackageName(packageName: String): Boolean =
    packageName.length <= 255 && PackageName.matches(packageName)

internal fun parseApkPureListing(url: String): ApkPureListing? {
    val match = ListingUrl.matchEntire(url) ?: return null
    val packageName = match.groupValues[2].takeIf(::isApkPurePackageName) ?: return null
    return ApkPureListing(url, packageName)
}

internal fun parseApkPureSearch(html: String, query: String, page: Int): SearchPage {
    val document = visibleMarkup(html)
    val schema = schemaObjects(html).filter { it.text("@type") == "ItemList" }
    val structuredResults = schema.flatMap { list ->
        list.array("itemListElement").orEmpty().mapNotNull { entry ->
            val row = entry as? JsonObject ?: return@mapNotNull null
            val item = row.obj("item") ?: row
            val listing = resultListing(item.text("url") ?: row.text("url")) ?: return@mapNotNull null
            listing.toApp(
                name = item.text("name") ?: row.text("name") ?: return@mapNotNull null,
                icon = imageUrl(item.text("image")).orEmpty(),
            )
        }
    }
    val cards = Tag.findAll(document).mapNotNull { tag ->
        val featured = tag.groupValues[1].equals("div", ignoreCase = true) && "data-dt-app" in tag.value
        if (!featured && !tag.groupValues[1].equals("a", ignoreCase = true)) return@mapNotNull null
        val attrs = attributes(tag.value)
        val classes = attrs.tokens("class")
        val start = tag.range.last + 1
        if (featured) {
            // 首条品牌结果的图标和标题是两个独立链接，包名在外层卡片上。
            if ("first" !in classes || "brand" !in classes) return@mapNotNull null
            val content = document.takeAfter(start, "</div>", 4096) ?: return@mapNotNull null
            val listing = resultListing(tags(content, "a").firstOrNull()?.get("href")) ?: return@mapNotNull null
            if (listing.packageName != attrs["data-dt-app"]) return@mapNotNull null
            return@mapNotNull listing.searchCard(content, attrs)
        }
        val row = "dd" in classes && "data-search-source" in attrs
        if (!row && classes.none(SearchClasses::contains)) return@mapNotNull null
        val listing = resultListing(attrs["href"]) ?: return@mapNotNull null
        val packageName = attrs["data-dt-package_name"] ?: attrs["data-dt-app"]
        if (packageName != null && packageName != listing.packageName) return@mapNotNull null
        val content = document.takeAfter(start, "</a>", 4096)
        if (row) return@mapNotNull content?.let { listing.searchCard(it) }
        val name = attrs["title"] ?: attrs["aria-label"] ?: content?.let(::plainText)
        val icon = content?.let { imageTags(it).firstNotNullOfOrNull(::imageFromTag) }
        listing.toApp(name?.takeIf(String::isNotBlank) ?: listing.packageName, icon.orEmpty())
    }
    val results = (structuredResults.asSequence() + cards).distinctBy { it.packageName }.take(60).toList()

    if (results.isEmpty() && schema.none { it.array("itemListElement")?.isEmpty() == true } &&
        !Tag.findAll(document).any { attributes(it.value).tokens("class").any(EmptyClasses::contains) }
    ) {
        throw MarketException("APKPure search response did not contain recognizable results")
    }
    val hasMore = results.isNotEmpty() && Tag.findAll(document).any { tag ->
        val attrs = attributes(tag.value)
        "next" in attrs.tokens("rel") && isNextPage(attrs["href"], query, page + 1)
    }
    return SearchPage(results, hasMore)
}

private fun ApkPureListing.searchCard(content: String, featured: Map<String, String>? = null): MarketAppInfo? {
    var name = ""
    var publisher = ""
    for (paragraph in Paragraph.findAll(content)) {
        val classes = attributes(paragraph.groupValues[1]).tokens("class")
        when {
            "p1" in classes -> name = plainText(paragraph.groupValues[2])
            "p2" in classes -> publisher = plainText(paragraph.groupValues[2])
        }
    }
    if (name.isBlank()) return null
    val icon = imageTags(content).firstNotNullOfOrNull(::imageFromTag).orEmpty()
    val app = toApp(name, icon, publisher)
    if (featured == null) return app
    val format = featured.releaseFormat()
    return app.copy(
        versionName = featured["data-dt-version"].orEmpty().take(256),
        versionCode = featured["data-dt-versioncode"]?.toLongOrNull()?.takeIf { it > 0 } ?: 0,
        apkSize = featured["data-dt-filesize"]?.toLongOrNull()?.takeIf { format == "APK" && it in 1..MAX_PACKAGE_SIZE } ?: 0,
        downloadBlockReason = when {
            format == "APK" -> ""
            format in BundleFormats -> UNSUPPORTED_FORMAT
            else -> APKPURE_UNVERIFIED_DOWNLOAD
        },
    )
}

internal fun parseApkPureDetail(html: String, packageName: String): AppDetail {
    val document = visibleMarkup(html)
    val canonicals = tags(document, "link").filter { "canonical" in it.tokens("rel") }.toList()
    val listing = canonicals.singleOrNull()?.get("href")?.let(::parseApkPureListing)
        ?.takeIf { it.packageName == packageName }
        ?: throw MarketException("APKPure did not confirm the requested package")
    val data = schemaObjects(html).singleOrNull { it.text("@type") == "MobileApplication" }
        ?: throw MarketException("APKPure detail response did not contain app metadata")
    val name = data.text("name") ?: throw MarketException("APKPure detail response did not include an app name")
    val version = data.text("version")?.takeIf { it.length <= 256 }.orEmpty()
    val release = tags(document, "a").filter { "dt-main-download-btn" in it.tokens("class") }.singleOrNull()
        ?.takeIf { version.isNotEmpty() && it["data-dt-package_name"] == packageName && it["data-dt-version"] == version }
    val versionCode = release?.get("data-dt-version_code")?.toLongOrNull()?.takeIf { it > 0 } ?: 0
    val size = release?.get("data-dt-file_size")?.toLongOrNull()?.takeIf { it in 1..MAX_PACKAGE_SIZE } ?: 0
    val format = release?.releaseFormat()
    val blockReason = when {
        format in BundleFormats -> UNSUPPORTED_FORMAT
        format == "APK" && versionCode > 0 && size > 0 && release["href"] == "${listing.url}/download" -> ""
        else -> APKPURE_UNVERIFIED_DOWNLOAD
    }
    val icon = imageTags(document).firstNotNullOfOrNull { attrs ->
        if (attrs["alt"] == "$name icon") imageFromTag(attrs) else null
    }.orEmpty()
    val category = data.text("applicationSubCategory") ?: data.text("applicationCategory").orEmpty()
    val rating = data.obj("aggregateRating")?.let { aggregate ->
        val score = (aggregate["ratingValue"] as? JsonPrimitive)?.doubleOrNull
        val maximum = (aggregate["bestRating"] as? JsonPrimitive)?.doubleOrNull ?: 5.0
        if (score != null && maximum in 1.0..100.0 && score in 0.0..maximum) score / maximum * 5 else null
    } ?: 0.0
    val count = data.obj("interactionStatistic")
        ?.takeIf { it.text("interactionType") in DownloadActionTypes }
        ?.get("userInteractionCount")?.let { (it as? JsonPrimitive)?.longOrNull }
        ?.coerceAtLeast(0) ?: 0
    val description = data.text("description").orEmpty().take(32_768)
    val brief = tags(document, "meta").firstOrNull { it["name"] == "description" }?.get("content")
        ?.take(500).orEmpty().ifBlank { description.take(120) }
    val screenshots = data.array("screenshot").orEmpty().asSequence()
        .mapNotNull { imageUrl((it as? JsonObject)?.text("url")) }
        .distinct().take(20).map { AppScreenshot(it, ScreenshotOrientation.PORTRAIT) }.toList()
    val app = listing.toApp(name, icon).copy(
        publisherName = data.obj("publisher")?.text("name").orEmpty(),
        versionName = version,
        versionCode = versionCode,
        apkSize = if (format == "APK") size else 0,
        ratingScore = rating,
        category = category,
        downloadCount = count,
        downloadBlockReason = blockReason,
    )
    return AppDetail(
        app = app,
        brief = brief,
        introduction = description,
        changeLog = "",
        category = category,
        ageClassification = "",
        downloadCount = count,
        registrationNum = "",
        privacyUrl = "",
        screenshots = screenshots,
        comments = emptyList(),
        sameDeveloperApps = emptyList(),
    )
}

internal fun parseApkPureDownload(html: String, app: MarketAppInfo): DownloadMeta {
    val document = visibleMarkup(html)
    val canonical = tags(document, "link").singleOrNull { "canonical" in it.tokens("rel") }?.get("href")
    val body = tags(document, "body").singleOrNull() ?: throw MarketException(APKPURE_UNVERIFIED_DOWNLOAD)
    val version = body["data-dt-version"]?.takeIf { it.isNotBlank() && it.length <= 256 }
    val code = body["data-version-code"]?.toLongOrNull()?.takeIf { it > 0 }
    val size = body["data-dt-filesize"]?.toLongOrNull()?.takeIf { it in 1..MAX_PACKAGE_SIZE }
    if (canonical != "${app.openLink}/download" || body["data-package-name"] != app.packageName ||
        body["data-dt-app"] != app.packageName || code == null || version == null || size == null
    ) throw MarketException(APKPURE_UNVERIFIED_DOWNLOAD)
    if ((app.versionCode > 0 && app.versionCode != code) || (app.versionName.isNotBlank() && app.versionName != version) ||
        (app.apkSize > 0 && app.apkSize != size)
    ) throw MarketException("APKPure returned a different release")
    val format = body.releaseFormat()
    if (format in BundleFormats) throw MarketException(UNSUPPORTED_FORMAT)
    // 主按钮指向会变化的 latest。只交付变体列表中与当前包名、版本号完全匹配的单 APK。
    val url = "https://d.apkpure.com/b/APK/${app.packageName}?versionCode=$code"
    if (format != "APK" || tags(document, "a").none { it["href"] == url && "download-btn" in it.tokens("class") }) {
        throw MarketException(APKPURE_UNVERIFIED_DOWNLOAD)
    }
    val digest = ApkDigest.find(document)?.groupValues?.get(1).orEmpty()
    return DownloadMeta(
        appId = app.appId,
        packageName = app.packageName,
        displayName = app.displayName,
        versionName = version,
        versionCode = code,
        url = url,
        size = size,
        parts = listOf(DownloadPart("base.apk", "base", url, size, hash = digest)),
        installedBaseApkPath = app.installedBaseApkPath,
        icon = app.icon,
        changeLog = app.changeLog,
        source = AppSource.APKPURE,
    )
}

private fun Map<String, String>.releaseFormat(): String? =
    get("data-dt-apkid")?.let { ReleaseMarker.matchEntire(it)?.groupValues?.get(1)?.uppercase() }

private fun ApkPureListing.toApp(name: String, icon: String, publisher: String = "") = MarketAppInfo(
    appId = 0,
    packageName = packageName,
    displayName = name.take(256),
    publisherName = publisher,
    versionName = "",
    versionCode = 0,
    icon = icon,
    apkSize = 0,
    ratingScore = 0.0,
    openLink = url,
    source = AppSource.APKPURE,
)

internal fun resultListing(value: String?): ApkPureListing? = value?.let {
    parseApkPureListing(if (it.startsWith('/')) "$APKPURE_ORIGIN$it" else it)
}

private fun isNextPage(value: String?, query: String, nextPage: Int): Boolean {
    if (value == null || value.length > 2048) return false
    val absolute = if (value.startsWith('/')) "$APKPURE_ORIGIN$value" else value
    if (!absolute.startsWith("$APKPURE_ORIGIN/search?") || '#' in absolute) return false
    val params = try {
        Url(absolute).parameters
    } catch (_: URLParserException) {
        return false
    } catch (_: IllegalArgumentException) {
        return false
    }
    return params.names() == setOf("q", "page") && params.getAll("q") == listOf(query) &&
        params.getAll("page") == listOf(nextPage.toString())
}

private fun visibleMarkup(html: String): String {
    if (Challenge.containsMatchIn(html)) throw MarketException("APKPure request blocked by a challenge")
    return NonContent.replace(html, "")
}

private fun schemaObjects(html: String): List<JsonObject> = Script.findAll(Comments.replace(html, ""))
    .filter { attributes(it.groupValues[1])["type"]?.equals("application/ld+json", ignoreCase = true) == true }
    .flatMap { script ->
        val parsed = try {
            Json.parseToJsonElement(script.groupValues[2])
        } catch (_: SerializationException) {
            return@flatMap emptySequence()
        }
        when (parsed) {
            is JsonObject -> sequenceOf(parsed) + parsed.array("@graph").orEmpty().asSequence().filterIsInstance<JsonObject>()
            is JsonArray -> parsed.asSequence().filterIsInstance<JsonObject>()
            else -> emptySequence()
        }
    }.toList()

private fun tags(markup: String, name: String) = Tag.findAll(markup)
    .filter { it.groupValues[1].equals(name, ignoreCase = true) }.map { attributes(it.value) }

private fun imageTags(markup: String) = tags(markup, "img")

private fun imageFromTag(attrs: Map<String, String>): String? =
    imageUrl(attrs["data-original"]) ?: imageUrl(attrs["data-src"]) ?: imageUrl(attrs["src"])

private fun imageUrl(value: String?): String? = value?.takeIf { it.length <= 2048 && ImageUrl.matches(it) }

private fun attributes(tag: String): Map<String, String> = Attribute.findAll(tag).associate { match ->
    val (name, doubleQuoted, singleQuoted, unquoted) = match.destructured
    name.lowercase() to decodeEntities(doubleQuoted.ifEmpty { singleQuoted.ifEmpty { unquoted } })
}

private fun Map<String, String>.tokens(name: String) = get(name).orEmpty().split(Whitespace).filter(String::isNotEmpty)

private fun String.takeAfter(start: Int, endTag: String, max: Int): String? {
    val fragment = substring(start, minOf(length, start + max + endTag.length))
    val end = fragment.indexOf(endTag, ignoreCase = true)
    return if (end >= 0) fragment.substring(0, end) else null
}

private fun plainText(markup: String): String = decodeEntities(AnyTag.replace(markup, " ")).replace(Whitespace, " ").trim()

private fun decodeEntities(text: String): String = Entity.replace(text) { match ->
    val entity = match.groupValues[1]
    when (entity) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> " "
        else -> {
            val point = if (entity.startsWith("#x", ignoreCase = true)) entity.drop(2).toIntOrNull(16)
            else entity.drop(1).toIntOrNull()
            when (point) {
                in 1..0xD7FF, in 0xE000..0xFFFF -> point!!.toChar().toString()
                in 0x10000..0x10FFFF -> {
                    val supplementary = point!! - 0x10000
                    "${(0xD800 + (supplementary shr 10)).toChar()}${(0xDC00 + (supplementary and 0x3FF)).toChar()}"
                }
                else -> match.value
            }
        }
    }
}

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)
private fun JsonObject.array(key: String) = get(key) as? JsonArray
private fun JsonObject.obj(key: String) = get(key) as? JsonObject

private const val MAX_PACKAGE_SIZE = 2L * 1024 * 1024 * 1024
private val PackageName = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")
private val ListingUrl = Regex("https://apkpure\\.com/([A-Za-z0-9][A-Za-z0-9_-]{0,199})/([A-Za-z0-9_.]{1,255})")
private val ImageUrl = Regex("""https://image\.winudf\.com/[^\s\\<>"']+""")
private val ReleaseMarker = Regex("b/([A-Za-z]{2,8})/[A-Za-z0-9_-]{1,512}")
private val ApkDigest = Regex("""SHA-?256:\s*</(?:div|span)>\s*<(?:p|span)\s+class=["']value["']>\s*([A-Fa-f0-9]{64})\s*<""")
private val Paragraph = Regex("""<p\b([^>]*)>(.*?)</p\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val BundleFormats = setOf("XAPK", "APKS", "AAB", "ZIP")
private val DownloadActionTypes = setOf("https://schema.org/DownloadAction", "http://schema.org/DownloadAction", "DownloadAction")
private val SearchClasses = setOf("search-title", "search-result-title", "search-app-item", "dt-search-item")
private val EmptyClasses = setOf("search-empty", "no-results", "search-no-result")
private val Tag = Regex("""<(a|img|link|meta|div|ul|section|p|body)\b[^>]{0,8192}>""", RegexOption.IGNORE_CASE)
private val Attribute = Regex("""\s+([A-Za-z_:][A-Za-z0-9_.:-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
private val AnyTag = Regex("<[^>]*>")
private val Whitespace = Regex("\\s+")
private val Entity = Regex("&(#(?:[xX][0-9A-Fa-f]{1,6}|[0-9]{1,7})|amp|lt|gt|quot|apos|nbsp);")
private val Comments = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
private val Script = Regex("<script\\b([^>]*)>(.*?)</script\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val NonContent = Regex("<!--.*?-->|<(script|style)\\b[^>]*>.*?</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val Challenge = Regex("""(?:id=["']challenge-form["']|/cdn-cgi/challenge-platform/)""", RegexOption.IGNORE_CASE)
