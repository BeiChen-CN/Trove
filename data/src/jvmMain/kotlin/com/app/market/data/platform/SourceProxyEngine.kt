package com.app.market.data.platform

import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.ProxyProtocol
import com.app.market.domain.repository.SourceProxyRepository
import com.app.market.domain.repository.SourceProxySettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpRequestPipeline
import io.ktor.client.request.HttpResponseData
import io.ktor.util.AttributeKey
import io.ktor.utils.io.InternalAPI
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import java.net.InetSocketAddress
import java.net.Proxy

fun createHttpClient(proxy: SourceProxyRepository): HttpClient =
    HttpClient(SourceProxyEngineFactory(CIO, proxy)) { installSharedHttp() }

internal class SourceProxyEngineFactory<T : HttpClientEngineConfig>(
    private val direct: HttpClientEngineFactory<T>,
    private val repository: SourceProxyRepository,
) : HttpClientEngineFactory<T> {
    override fun create(block: T.() -> Unit): HttpClientEngine =
        SourceProxyEngine(direct.create(block), repository)
}

private val RepositoryKey = AttributeKey<SourceProxyRepository>("market.source.proxy.repository")
internal val RequestSource = AttributeKey<AppSource>("market.source.proxy.source")
internal val HttpClient.sourceProxyRepository: SourceProxyRepository get() = attributes[RepositoryKey]

internal fun SourceProxySettings.toJavaProxy(): Proxy = Proxy(
    when (protocol) {
        ProxyProtocol.HTTP -> Proxy.Type.HTTP
        ProxyProtocol.SOCKS5 -> Proxy.Type.SOCKS
    },
    InetSocketAddress.createUnresolved(host, port),
)

/**
 * 在引擎层接入，使用 HttpClient(http.engine) 隔离 cookie 的客户端也会应用同一策略。
 * Ktor 执行引擎时会切换协程上下文，提前把来源存入请求属性，重试和跨域重定向均沿用它。
 */
@OptIn(InternalAPI::class)
private class SourceProxyEngine(
    private val direct: HttpClientEngine,
    private val repository: SourceProxyRepository,
) : HttpClientEngineBase("market-source") {
    override val config get() = direct.config
    override val supportedCapabilities get() = direct.supportedCapabilities
    private var active: Route? = null

    init {
        coroutineContext.job.invokeOnCompletion {
            direct.close()
            synchronized(this) { active?.engine?.close() }
        }
    }

    override fun install(client: HttpClient) {
        client.attributes.put(RepositoryKey, repository)
        client.requestPipeline.intercept(HttpRequestPipeline.Before) {
            if (!context.attributes.contains(RequestSource)) {
                val source = currentCoroutineContext()[ProxySource]?.source ?: sourceForHost(context.url.host)
                if (source != null) context.attributes.put(RequestSource, source)
            }
        }
        super.install(client)
    }

    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        val source = data.attributes.getOrNull(RequestSource) ?: return direct.execute(data)
        val settings = repository.current()
        if (!settings.appliesTo(source)) return direct.execute(data)

        // 固定代理地址，禁止代理故障后直连。切换地址时等旧连接的在途请求结束再回收。
        val route = acquire(settings)
        data.executionContext.invokeOnCompletion { release(route) }
        return route.engine.execute(data)
    }

    private class Route(val settings: SourceProxySettings) {
        val engine = OkHttp.create { proxy = settings.toJavaProxy() }
        var users = 0
    }

    private fun acquire(settings: SourceProxySettings): Route = synchronized(this) {
        val previous = active
        val route = if (previous != null && previous.settings == settings) previous else {
            val next = Route(settings)
            active = next
            if (previous?.users == 0) previous.engine.close()
            next
        }
        route.users++
        route
    }

    private fun release(route: Route) = synchronized(this) {
        route.users--
        if (route !== active && route.users == 0) route.engine.close()
    }
}

// 图片加载、登录和直接调用商店 API 时可能没有上层来源。仅匹配完整域名或其子域。
private val storeDomains = buildMap {
    fun add(source: AppSource, vararg hosts: String) = hosts.forEach { put(it, source) }
    add(AppSource.GOOGLE, "play.google.com", "play.googleapis.com", "android.clients.google.com",
        "googleusercontent.com", "gvt1.com", "api.auroraoss.com")
    add(AppSource.GITHUB, "github.com", "githubusercontent.com", "githubassets.com")
    add(AppSource.GITLAB, "gitlab.com", "gitlab-static.net")
    add(AppSource.LSPOSED, "modules.lsposed.org")
    add(AppSource.FDROID, "f-droid.org", "mirrors.nju.edu.cn")
    add(AppSource.FDROID_TUNA, "mirrors.tuna.tsinghua.edu.cn")
    add(AppSource.IZZYONDROID, "apt.izzysoft.de")
    add(AppSource.APKPURE, "apkpure.com", "apkpure.net", "winudf.com")
    add(AppSource.APTOIDE, "aptoide.com")
    add(AppSource.HULUXIA, "huluxia.com")
    add(AppSource.CCPLAY, "ccplay.cc")
    add(AppSource.GHZS, "ghzs.com")
    add(AppSource.LENOVO, "lenovomm.com")
    add(AppSource.NUBIA, "nubia.com")
    add(AppSource.XIAOMI, "market.xiaomi.com", "app.mi.com", "mi-img.com")
    add(AppSource.VIVO, "vivo.com.cn")
    add(AppSource.WANDOUJIA, "wandoujia.com", "pp.cn")
    add(AppSource.OPPO, "heytapmobi.com", "heytapmobile.com")
    add(AppSource.SAMSUNG, "samsungapps.com", "galaxyappstore.com")
    add(AppSource.HONOR, "hihonorcloud.com", "hihonorcdn.com")
    add(AppSource.HUAWEI, "hispace.dbankcloud.com", "hispace.hicloud.com")
    add(AppSource.TAPTAP, "taptapdada.com", "taptap.cn", "taptap.com", "tapimg.com")
    add(AppSource.KUAIBAO, "3839.com")
    add(AppSource.APPCHINA, "appchina.com", "yingyonghui.com")
    add(AppSource.TENCENT, "sj.qq.com", "upage.html5.qq.com", "myapp.com")
    add(AppSource.COOLAPK, "coolapk.com", "coolapkmarket.com")
    add(AppSource.BOX7723, "7723.cn")
    add(AppSource.GAME4399, "4399.cn", "yxhapi.com")
    add(AppSource.X360, "app.so.com")
    add(AppSource.SHOUDJI, "shouji.com.cn")
    add(AppSource.HAIS, "apk.hais.pw")
}

internal fun sourceForHost(host: String): AppSource? {
    var name = host.trimEnd('.').lowercase()
    while (true) {
        storeDomains[name]?.let { return it }
        val dot = name.indexOf('.')
        if (dot < 0) return null
        name = name.substring(dot + 1)
    }
}
