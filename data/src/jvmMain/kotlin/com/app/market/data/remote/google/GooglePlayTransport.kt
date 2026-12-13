package com.app.market.data.remote.google

import com.app.market.data.platform.RequestSource
import com.app.market.data.platform.sourceProxyRepository
import com.app.market.data.platform.toJavaProxy
import com.app.market.domain.model.download.GooglePlayDeviceSnapshot
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.SourceProxyRepository
import com.app.market.domain.repository.SourceProxySettings
import com.aurora.gplayapi.engine.OkHttpEngine
import com.aurora.gplayapi.net.HttpEngine
import com.aurora.gplayapi.net.HttpResponse
import com.aurora.gplayapi.net.PlayRequest
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpHeaders
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** gplayapi 自行发起匿名会话、详情和交付请求。逐次选路，切换代理时保留设备和会话。 */
internal class GooglePlayTransport(private val repository: SourceProxyRepository) : HttpEngine {
    private val client = OkHttpClient.Builder().callTimeout(120, TimeUnit.SECONDS).build()
    private val direct = OkHttpEngine(client)
    private var proxied: Pair<SourceProxySettings, OkHttpEngine>? = null

    override suspend fun execute(request: PlayRequest): HttpResponse {
        val settings = repository.current()
        val engine = if (settings.appliesTo(AppSource.GOOGLE)) proxyEngine(settings) else direct
        return engine.execute(request)
    }

    private fun proxyEngine(settings: SourceProxySettings): OkHttpEngine = synchronized(this) {
        val cached = proxied
        if (cached != null && cached.first == settings) return cached.second
        val engine = OkHttpEngine(client.newBuilder().proxy(settings.toJavaProxy()).build())
        proxied = settings to engine
        engine
    }
}

internal class GooglePlayDeliveryClients(private val http: HttpClient) {
    private val clients = ConcurrentHashMap<GooglePlayDeviceSnapshot, GooglePlayDeliveryClient>()

    operator fun get(snapshot: GooglePlayDeviceSnapshot?): GooglePlayDeliveryClient =
        clients.computeIfAbsent(snapshot ?: legacyGooglePlaySnapshot()) {
            GooglePlayDeliveryClient(it, http.sourceProxyRepository)
        }
}

/** 仅共享路由引擎，不继承商店的 cookie 存储、自动跳转及重试策略。 */
internal fun HttpClient.googlePlayDownloadClient(): HttpClient = HttpClient(engine) {
    expectSuccess = false
    followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
        connectTimeoutMillis = 20_000L
        socketTimeoutMillis = 60_000L
    }
}

internal suspend fun HttpClient.prepareGooglePlayDownload(url: HttpUrl, origin: HttpUrl, cookie: String) =
    prepareGet(url.toString()) {
        attributes.put(RequestSource, AppSource.GOOGLE)
        header(HttpHeaders.AcceptEncoding, "identity")
        if (cookie.isNotEmpty() && url.scheme == origin.scheme && url.host == origin.host && url.port == origin.port) {
            header(HttpHeaders.Cookie, cookie)
        }
    }
