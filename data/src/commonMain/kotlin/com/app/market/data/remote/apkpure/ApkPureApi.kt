package com.app.market.data.remote.apkpure

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.utils.io.readAvailable

internal class ApkPureApi(private val http: HttpClient) {
    suspend fun search(keyword: String, page: Int): SearchPage {
        val query = keyword.trim()
        if (query.isEmpty() || page !in 0 until PAGE_LIMIT) return SearchPage(emptyList(), false)
        if (query.length > 256) throw MarketException("APKPure search query is too long")
        val html = getHtml("$APKPURE_ORIGIN/search", query, page + 1)
        val result = parseApkPureSearch(html, query, page + 1)
        return result.copy(hasMore = result.hasMore && page + 1 < PAGE_LIMIT)
    }

    private suspend fun listingUrl(packageName: String, hintUrl: String): String {
        if (!isApkPurePackageName(packageName)) throw MarketException("Invalid APKPure package name")
        return if (hintUrl.isBlank()) {
            search(packageName, 0).items.firstOrNull { it.packageName == packageName }?.openLink
                ?: throw MarketException("APKPure has no listing for the requested package")
        } else {
            parseApkPureListing(hintUrl)?.takeIf { it.packageName == packageName }?.url
                ?: throw MarketException("Invalid APKPure listing URL")
        }
    }

    suspend fun detail(packageName: String, hintUrl: String): AppDetail {
        val listing = listingUrl(packageName, hintUrl)
        return parseApkPureDetail(getHtml(listing, listingPackage = packageName), packageName)
    }

    suspend fun downloadMeta(app: MarketAppInfo): DownloadMeta {
        if (app.source != AppSource.APKPURE) throw MarketException("Invalid APKPure app")
        if (app.downloadBlockReason.isNotBlank()) throw MarketException(app.downloadBlockReason)
        // 暂停的任务仅保存包名与版本，恢复时重新定位详情页，仍按原版本校验下载信息。
        val url = listingUrl(app.packageName, app.openLink)
        val target = if (url == app.openLink) app else app.copy(openLink = url)
        return parseApkPureDownload(getHtml("$url/download"), target)
    }

    private suspend fun getHtml(
        url: String,
        query: String? = null,
        page: Int = 1,
        listingPackage: String? = null,
    ): String {
        // 仅复用传输引擎。请求不继承共享客户端的 Cookie、鉴权、重试或重定向插件。
        val client = HttpClient(http.engine) {
            followRedirects = false
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 10_000
            }
        }
        try {
            var target = url
            while (true) {
                val html = client.prepareGet(target) {
                    accept(ContentType.Text.Html)
                    if (query != null) {
                        parameter("q", query)
                        if (page > 1) parameter("page", page)
                    }
                }.execute { response ->
                    val status = response.status.value
                    if (response.headers["Cf-Mitigated"].equals("challenge", ignoreCase = true)) {
                        throw MarketException("APKPure request blocked by a challenge (HTTP $status)")
                    }
                    // 官网更名后旧详情链接会重定向一次，只允许同站、同包名的新详情页。
                    if (listingPackage != null && target == url && status in REDIRECTS) {
                        val next = resultListing(response.headers[HttpHeaders.Location])
                        if (next != null && next.packageName == listingPackage && next.url != target) {
                            target = next.url
                            return@execute null
                        }
                    }
                    if (status != 200) throw MarketException("APKPure request failed: HTTP $status")
                    if (response.contentType()?.withoutParameters() != ContentType.Text.Html) {
                        throw MarketException("Invalid APKPure response content type")
                    }
                    if ((response.contentLength() ?: 0) > MAX_HTML_BYTES) {
                        throw MarketException("APKPure response is too large")
                    }
                    val channel = response.bodyAsChannel()
                    val bytes = ByteArray(MAX_HTML_BYTES + 1)
                    var size = 0
                    while (size < bytes.size) {
                        val read = channel.readAvailable(bytes, size, bytes.size - size)
                        if (read < 0) break
                        size += read
                    }
                    if (size > MAX_HTML_BYTES) throw MarketException("APKPure response is too large")
                    bytes.decodeToString(endIndex = size)
                }
                if (html != null) return html
            }
        } finally {
            client.close()
        }
    }

    private companion object {
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        const val PAGE_LIMIT = 50
        const val MAX_HTML_BYTES = 2 * 1024 * 1024
    }
}
