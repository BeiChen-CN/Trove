package com.app.market.data.install.network

import com.app.market.data.platform.SourceProxyEngineFactory
import com.app.market.domain.repository.SourceProxyRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.plugins.cookies.HttpCookies

internal class InstallHttpClient(proxy: SourceProxyRepository) {
    // Android 配置了域名级 network_security_config，必须走 OkHttp 的域名感知 TrustManager（CIO 仅调用双参 checkServerTrusted）。
    val client = HttpClient(SourceProxyEngineFactory(OkHttp, proxy)) {
        expectSuccess = false
        install(HttpCookies) {
            storage = AcceptAllCookiesStorage()
        }
        install(HttpTimeout) {
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            connectTimeoutMillis = 20_000L
            socketTimeoutMillis = 60_000L
        }
        install(HttpRequestRetry) {
            retryOnExceptionOrServerErrors(maxRetries = 3)
            exponentialDelay(base = 2.0, maxDelayMs = 8_000)
        }
    }
}
