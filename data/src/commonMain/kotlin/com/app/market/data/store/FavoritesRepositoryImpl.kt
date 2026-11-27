package com.app.market.data.store

import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.local.StringPreferenceKey
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.FavoriteApp
import com.app.market.domain.repository.FavoritesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal class FavoritesRepositoryImpl(private val preferences: PreferencesDataSource) : FavoritesRepository {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    override val favorites: Flow<List<FavoriteApp>> = preferences.observe(Key).map(::decode)

    override suspend fun toggle(app: FavoriteApp): Boolean = lock.withLock {
        val current = decode(preferences.read(Key))
        if (current.any { it.source == app.source && it.appId == app.appId && it.packageName == app.packageName }) {
            write(current.filterNot { it.source == app.source && it.appId == app.appId && it.packageName == app.packageName })
            false
        } else {
            // 最新的排在最前；超过上限时丢弃最早收藏的条目。
            write((listOf(app) + current).take(MaxEntries))
            true
        }
    }

    override suspend fun remove(app: FavoriteApp) = lock.withLock {
        write(decode(preferences.read(Key)).filterNot { it.source == app.source && it.appId == app.appId && it.packageName == app.packageName })
        Unit
    }

    private suspend fun write(items: List<FavoriteApp>) {
        preferences.put(Key, json.encodeToString(items.map { Stored(it.appId, it.packageName, it.displayName, it.icon, it.source, it.openLink, it.addedAt) }))
    }

    private fun decode(raw: String?): List<FavoriteApp> = raw?.takeIf(String::isNotBlank)?.let {
        runCatching { json.decodeFromString<List<Stored>>(it) }.getOrNull()
    }.orEmpty().filter { it.packageName.isNotBlank() && it.appId != 0L }
        .map { FavoriteApp(it.appId, it.packageName, it.displayName, it.icon, it.source, it.openLink, it.addedAt) }

    @Serializable
    private data class Stored(
        val appId: Long,
        val packageName: String,
        val displayName: String,
        val icon: String = "",
        val source: AppSource,
        val openLink: String = "",
        val addedAt: Long = 0,
    )

    private companion object {
        val Key = StringPreferenceKey("favorites", "apps")
        const val MaxEntries = 500
    }
}
