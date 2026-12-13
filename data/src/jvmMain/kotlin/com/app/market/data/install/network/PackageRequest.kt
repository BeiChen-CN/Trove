package com.app.market.data.install.network

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode

// 应用汇对 HEAD 直接返回大小，GET 才给出带签名的 HTTP 地址。只允许该网关到指定 CDN 的一次 HTTPS 升级。
private const val AppchinaGateway = "https://mobile.d.appchina.com/"
private const val AppchinaCdn = "qn.yingyonghui.com/apk/"

// 应用汇每次跳转都会刷新签名，只有已知网关和 CDN 的这两个参数不参与断点身份比较。
// 实际请求仍使用完整签名，拼接还要求强 ETag、长度和范围一致。
internal fun packageResourceIdentity(original: String, resolved: String): String {
    if (!original.startsWith(AppchinaGateway) || !resolved.startsWith("https://$AppchinaCdn")) return resolved
    val query = resolved.substringAfter('?', "")
    if (query.isEmpty()) return resolved
    val stable = query.split('&').filterNot { it.startsWith("sign=") || it.startsWith("t=") }.joinToString("&")
    return if (stable.isEmpty()) resolved.substringBefore('?') else resolved.substringBefore('?') + "?" + stable
}

internal suspend fun <T> HttpClient.getPackage(
    url: String,
    configure: HttpRequestBuilder.() -> Unit,
    consume: suspend (HttpResponse) -> T,
): T = prepareGet(url, configure).execute { response ->
    val location = response.headers[HttpHeaders.Location]
    if (response.status != HttpStatusCode.Found || location == null ||
        !url.startsWith(AppchinaGateway) || !response.request.url.toString().startsWith(AppchinaGateway) ||
        !location.startsWith("http://$AppchinaCdn")
    ) return@execute consume(response)

    prepareGet("https:" + location.removePrefix("http:")) {
        configure()
        headers.remove(HttpHeaders.Authorization)
        headers.remove(HttpHeaders.Cookie)
    }.execute(consume)
}
