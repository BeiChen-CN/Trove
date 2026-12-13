package com.app.market.data.platform

import com.app.market.domain.model.market.AppSource
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.plugins.cookies.HttpCookies
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** 来源随协程传播，跨线程、并发下载或跳转至第三方 CDN 时无需把标记写入请求头。 */
internal class ProxySource(val source: AppSource) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ProxySource>
}

internal suspend fun <T> withProxySource(source: AppSource, block: suspend CoroutineScope.() -> T): T =
    withContext(ProxySource(source), block)

internal fun HttpClientConfig<*>.installSharedHttp() {
    install(HttpCookies) {
        storage = AcceptAllCookiesStorage()
    }
    install(HttpTimeout) {
        requestTimeoutMillis = 60_000
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = 30_000
    }
    // 地铁/电梯里的一次瞬断不该把整次检查更新或搜索打成失败态；这些请求语义上都是幂等的
    install(HttpRequestRetry) {
        retryOnExceptionOrServerErrors(maxRetries = 2)
        exponentialDelay(base = 2.0, maxDelayMs = 4_000)
    }
}
