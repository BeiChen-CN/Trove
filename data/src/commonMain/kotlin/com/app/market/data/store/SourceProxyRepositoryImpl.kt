package com.app.market.data.store

import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.local.StringPreferenceKey
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.ProxyProtocol
import com.app.market.domain.repository.SourceProxyRepository
import com.app.market.domain.repository.SourceProxySettings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal class SourceProxyRepositoryImpl(private val preferences: PreferencesDataSource) : SourceProxyRepository {
    private val key = StringPreferenceKey("network", "source_proxy")
    private val lock = Mutex()
    private var cached: SourceProxySettings? = null

    override suspend fun current(): SourceProxySettings = lock.withLock {
        cached ?: (preferences.read(key)?.let { value ->
            val stored = Json.decodeFromString<StoredProxy>(value)
            SourceProxySettings(stored.enabled, ProxyProtocol.valueOf(stored.protocol), stored.host, stored.port,
                stored.sources.mapNotNullTo(linkedSetOf(), AppSource::fromToken)).also { require(it.valid) }
        } ?: SourceProxySettings()).also { cached = it }
    }

    override suspend fun save(settings: SourceProxySettings) = lock.withLock {
        require(settings.valid)
        val stored = StoredProxy(settings.enabled, settings.protocol.name, settings.host, settings.port,
            settings.sources.map { it.token })
        preferences.put(key, Json.encodeToString(stored))
        cached = settings.copy(sources = settings.sources.toSet())
    }

    @Serializable
    private data class StoredProxy(
        val enabled: Boolean, val protocol: String, val host: String, val port: Int, val sources: List<String>,
    )
}
