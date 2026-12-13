package com.app.market.domain.repository

import com.app.market.domain.model.market.AppSource

enum class ProxyProtocol { HTTP, SOCKS5 }

data class SourceProxySettings(
    val enabled: Boolean = false,
    val protocol: ProxyProtocol = ProxyProtocol.HTTP,
    val host: String = "127.0.0.1",
    val port: Int = 7890,
    val sources: Set<AppSource> = emptySet(),
) {
    val valid: Boolean get() = port in 1..65535 && (!enabled || sources.isNotEmpty()) &&
        (host == "::1" || host.length in 1..253 && host.split('.').all(HostLabel::matches))

    fun appliesTo(source: AppSource?): Boolean = enabled &&
        (source in sources || source == AppSource.FDROID_TUNA && AppSource.FDROID in sources)

    private companion object {
        val HostLabel = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")
    }
}

interface SourceProxyRepository {
    suspend fun current(): SourceProxySettings
    suspend fun save(settings: SourceProxySettings)
}
