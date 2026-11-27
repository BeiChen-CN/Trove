package com.app.market.data.store

import com.app.market.data.local.BooleanPreferenceKey
import com.app.market.data.local.PreferencesDataSource
import com.app.market.domain.repository.SelfUpdatePreferences
import kotlinx.coroutines.flow.Flow

internal class SelfUpdatePreferencesRepositoryImpl(private val preferences: PreferencesDataSource) : SelfUpdatePreferences {
    private val key = BooleanPreferenceKey("features", "self_update_on_launch")

    override val checkOnLaunch: Flow<Boolean> = preferences.observe(key)

    override suspend fun setCheckOnLaunch(enabled: Boolean) = preferences.put(key, enabled)
}
