package com.app.market.data.platform

import com.app.market.domain.repository.SourceProxyRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

/** Android 端沿用厂商风控要求的平台 TLS 栈。 */
fun createAndroidHttpClient(proxy: SourceProxyRepository): HttpClient =
    HttpClient(SourceProxyEngineFactory(OkHttp, proxy)) { installSharedHttp() }
