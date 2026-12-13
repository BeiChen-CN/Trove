package com.app.market.data.download

import com.app.market.domain.model.install.InstallRequest
import com.app.market.domain.model.install.InstallSource
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.SourceProxySettings

/** 系统下载器无法应用按源代理、自定义重定向和私有凭据，交由内置下载器处理。 */
internal fun InstallRequest.systemDownloadSource(proxy: SourceProxySettings): InstallSource.Remote? {
    val remote = artifacts.singleOrNull()?.source as? InstallSource.Remote ?: return null
    if (marketSource == null || proxy.appliesTo(marketSource) || marketSource == AppSource.APPCHINA ||
        marketSource == AppSource.GOOGLE || !remote.url.startsWith("https://", ignoreCase = true)) return null
    if (remote.headers.keys.any { !it.equals("User-Agent", true) && !it.equals("Referer", true) }) return null
    return remote
}
