package com.app.market.data.remote.aptoide

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppScreenshot
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.ScreenshotOrientation
import com.app.market.domain.model.market.SearchPage
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.URLParserException
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

internal class AptoideApi(private val http: HttpClient) {
    suspend fun search(keyword: String, page: Int): SearchPage {
        val query = keyword.trim()
        if (query.isEmpty() || page !in 0 until MAX_RESULTS / PAGE_SIZE) return SearchPage(emptyList(), false)
        if (query.length > MAX_QUERY_LENGTH) throw MarketException("Aptoide search query is too long")
        val offset = page * PAGE_SIZE
        val result = request("apps/search", "query" to query, "limit" to PAGE_SIZE, "offset" to offset)
            .obj("datalist") ?: throw invalidResponse()
        val rows = result.array("list") ?: throw invalidResponse()
        val total = result.number("total")?.takeIf { it >= 0 } ?: throw invalidResponse()
        val next = offset + PAGE_SIZE
        val hasMore = rows.isNotEmpty() && result.number("next") == next.toLong() &&
            next < total.coerceAtMost(MAX_RESULTS.toLong())
        return SearchPage(
            items = rows.asSequence().take(PAGE_SIZE)
                .mapNotNull { (it as? JsonObject)?.toMarketApp() }
                .distinctBy { it.packageName }
                .toList(),
            hasMore = hasMore,
        )
    }

    suspend fun detail(packageName: String): AppDetail {
        val data = appMetadata(packageName)
        val app = data.toMarketApp() ?: throw invalidResponse()
        val media = data.obj("media")
        val description = media?.text("description").orEmpty()
        val screenshots = media?.array("screenshots").orEmpty().asSequence()
            .mapNotNull { (it as? JsonObject)?.toScreenshot() }
            .distinctBy { it.url }
            .take(MAX_SCREENSHOTS)
            .toList()
        return AppDetail(
            app = app,
            brief = media?.text("summary").orEmpty().ifBlank { description.take(120) },
            introduction = description,
            changeLog = app.changeLog,
            category = app.category,
            ageClassification = data.obj("age")?.text("title").orEmpty(),
            downloadCount = app.downloadCount,
            registrationNum = "",
            privacyUrl = data.obj("developer")?.text("privacy")?.takeIf { httpsUrl(it) != null }.orEmpty(),
            screenshots = screenshots,
            comments = emptyList(),
            sameDeveloperApps = emptyList(),
        )
    }

    suspend fun downloadMeta(app: MarketAppInfo): DownloadMeta {
        val data = appMetadata(app.packageName, app.appId)
        val selected = data.toMarketApp() ?: throw invalidResponse()
        if ((app.versionCode > 0 && app.versionCode != selected.versionCode) ||
            (app.versionName.isNotBlank() && app.versionName != selected.versionName)
        ) {
            throw MarketException("Aptoide returned a different app version")
        }
        if (selected.downloadBlockReason.isNotEmpty()) throw MarketException(selected.downloadBlockReason)

        val file = data.obj("file") ?: throw invalidResponse()
        val size = file.number("filesize")?.takeIf { it in 1..MAX_APK_BYTES }
            ?: throw MarketException("Invalid Aptoide APK size")
        if (data.number("size")?.let { it != size } == true || (app.apkSize > 0 && app.apkSize != size)) {
            throw MarketException("Aptoide APK size does not match the selected app")
        }
        val checksum = file.text("md5sum")?.takeIf(MD5::matches)?.lowercase()
            ?: throw MarketException("Invalid Aptoide APK checksum")
        val url = safeApkUrl(file.text("path")) ?: safeApkUrl(file.text("path_alt"))
            ?: throw MarketException("Invalid Aptoide APK URL")
        return DownloadMeta(
            appId = selected.appId,
            packageName = selected.packageName,
            displayName = selected.displayName,
            versionName = selected.versionName,
            versionCode = selected.versionCode,
            url = url,
            size = size,
            parts = listOf(DownloadPart(name = "base.apk", type = "base", url = url, size = size, hash = checksum)),
            installedBaseApkPath = app.installedBaseApkPath,
            icon = selected.icon,
            changeLog = selected.changeLog,
            source = AppSource.APTOIDE,
        )
    }

    private suspend fun appMetadata(packageName: String, appId: Long = 0): JsonObject {
        if (!validPackage(packageName) || appId < 0) throw MarketException("Invalid Aptoide app identifier")
        val key = if (appId > 0) "app_id" to appId else "package_name" to packageName
        val node = request("app/get", key, "nodes" to "meta").obj("nodes")?.obj("meta")
            ?: throw invalidResponse()
        if (node.obj("info")?.text("status") != "OK") throw invalidResponse()
        val data = node.obj("data") ?: throw invalidResponse()
        if (data.text("package") != packageName || (appId > 0 && data.number("id") != appId)) {
            throw MarketException("Aptoide returned a different app")
        }
        return data
    }

    private suspend fun request(endpoint: String, vararg parameters: Pair<String, Any>): JsonObject {
        // 复用传输引擎，为公开元数据请求禁用重定向并避免继承 Cookie。
        val client = HttpClient(http.engine) {
            followRedirects = false
            expectSuccess = false
            install(HttpTimeout) { requestTimeoutMillis = 15_000 }
        }
        try {
            return client.prepareGet("$API_BASE/$endpoint") {
                parameters.forEach { (name, value) -> parameter(name, value) }
            }.execute { response ->
                if (!response.status.isSuccess()) {
                    throw MarketException("Aptoide request failed: HTTP ${response.status.value}")
                }
                if ((response.contentLength() ?: 0) > MAX_RESPONSE_BYTES) throw invalidResponse()
                val channel = response.bodyAsChannel()
                val bytes = ByteArray(MAX_RESPONSE_BYTES + 1)
                var size = 0
                while (size < bytes.size) {
                    val count = channel.readAvailable(bytes, size, bytes.size - size)
                    if (count < 0) break
                    size += count
                }
                if (size > MAX_RESPONSE_BYTES) throw invalidResponse()
                val root = try {
                    Json.parseToJsonElement(bytes.decodeToString(endIndex = size)) as? JsonObject
                } catch (error: SerializationException) {
                    throw invalidResponse(error)
                } ?: throw invalidResponse()
                if (root.obj("info")?.text("status") != "OK") throw invalidResponse()
                root
            }
        } finally {
            client.close()
        }
    }

    private fun JsonObject.toMarketApp(): MarketAppInfo? {
        val id = number("id")?.takeIf { it > 0 } ?: return null
        val packageName = text("package")?.takeIf(::validPackage) ?: return null
        val file = obj("file") ?: return null
        val versionCode = file.number("vercode")?.takeIf { it > 0 } ?: return null
        val versionName = file.text("vername")?.takeIf { it.length <= 256 } ?: return null
        val stats = obj("stats")
        val rating = stats?.obj("rating") ?: stats?.obj("prating")
        val size = file.number("filesize") ?: number("size") ?: 0
        val username = text("uname")?.takeIf(StoreSlug::matches)
        return MarketAppInfo(
            appId = id,
            packageName = packageName,
            displayName = text("name") ?: packageName,
            publisherName = obj("developer")?.text("name").orEmpty(),
            versionName = versionName,
            versionCode = versionCode,
            icon = safeImageUrl(text("icon")).orEmpty(),
            apkSize = size.takeIf { it in 1..MAX_APK_BYTES } ?: 0,
            ratingScore = (rating?.get("avg") as? JsonPrimitive)?.doubleOrNull?.takeIf { it in 0.0..5.0 } ?: 0.0,
            changeLog = obj("media")?.text("news").orEmpty(),
            openLink = username?.let { "https://$it.en.aptoide.com/" }.orEmpty(),
            downloadBlockReason = if (hasBundle() || file.hasBundle()) UNSUPPORTED_BUNDLE else "",
            source = AppSource.APTOIDE,
            downloadCount = stats?.number("downloads")?.coerceAtLeast(0) ?: 0,
        )
    }

    private fun JsonObject.toScreenshot(): AppScreenshot? {
        val url = safeImageUrl(text("url")) ?: return null
        val width = number("width") ?: 0
        val height = number("height") ?: 0
        val orientation = if (width > height) ScreenshotOrientation.LANDSCAPE else ScreenshotOrientation.PORTRAIT
        return AppScreenshot(url, orientation)
    }

    private companion object {
        const val API_BASE = "https://ws75.aptoide.com/api/7"
        const val PAGE_SIZE = 20
        const val MAX_RESULTS = 1_000
        const val MAX_QUERY_LENGTH = 256
        const val MAX_RESPONSE_BYTES = 1024 * 1024
        const val MAX_APK_BYTES = 2L * 1024 * 1024 * 1024
        const val MAX_SCREENSHOTS = 30
        const val UNSUPPORTED_BUNDLE = "Aptoide split APK and OBB downloads are unsupported"
        val PackageName = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")
        val StoreSlug = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
        val MD5 = Regex("[a-fA-F0-9]{32}")
        val ApkUrl = Regex("https://pool\\.apk\\.aptoide\\.com/(?:[A-Za-z0-9_-]+/)+[A-Za-z0-9_-][A-Za-z0-9._-]*\\.apk")
        val BundleFields = listOf("aab", "obb", "splits", "required_splits", "split_apks")

        fun invalidResponse(cause: Throwable? = null) = MarketException("Invalid Aptoide response", cause)
        fun validPackage(packageName: String) = packageName.length <= 255 && PackageName.matches(packageName)
        fun safeApkUrl(value: String?) = value?.takeIf { it.length <= 2048 && ApkUrl.matches(it) }
        fun safeImageUrl(value: String?) = value?.takeIf { httpsUrl(it)?.host == "pool.img.aptoide.com" }

        fun httpsUrl(value: String): Url? {
            if (value.length > 2048 || !value.startsWith("https://") || value.any { it <= ' ' || it == '\\' }) return null
            val url = try {
                Url(value)
            } catch (_: URLParserException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
            return url.takeIf {
                it.protocol == URLProtocol.HTTPS && it.host.isNotBlank() && it.port == 443 &&
                    it.user == null && it.password == null
            }
        }

        fun JsonObject.hasBundle() = BundleFields.any { key ->
            when (val marker = get(key)) {
                null, JsonNull -> false
                is JsonArray -> marker.isNotEmpty()
                is JsonPrimitive -> marker.content != "false"
                else -> true
            }
        }

        fun JsonObject.obj(key: String) = get(key) as? JsonObject
        fun JsonObject.array(key: String) = get(key) as? JsonArray
        fun JsonObject.text(key: String): String? =
            (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

        fun JsonObject.number(key: String): Long? = (get(key) as? JsonPrimitive)?.longOrNull
    }
}
