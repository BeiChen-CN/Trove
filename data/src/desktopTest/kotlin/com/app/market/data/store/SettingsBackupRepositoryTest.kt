package com.app.market.data.store

import com.app.market.data.local.BackupPreferencesDataSource
import com.app.market.data.local.BooleanPreferenceKey
import com.app.market.data.local.PreferenceChanges
import com.app.market.data.local.StringPreferenceKey
import com.app.market.data.local.preferences.UpdatePreferenceKeys
import com.app.market.domain.repository.SettingsBackupPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse

class SettingsBackupRepositoryTest {
    @Test
    fun restoresSubscriptionsAndSourcePreferencesWhileKeepingLocalConflicts() = runTest {
        val subscription = StringPreferenceKey("release_sources", "github.com.example.test")
        val filter = StringPreferenceKey("release_asset_filters", "github.example/app#com.example.test")
        val favorite = StringPreferenceKey("favorites", "apps")
        val favoriteJson = """[{"appId":7,"packageName":"com.example.app","displayName":"Example","icon":"","source":"xiaomi","openLink":"","addedAt":1}]"""
        val token = StringPreferenceKey("features", "github_pat")
        val old = BackupMemoryPreferences().apply {
            put(subscription, "https://github.com/example/app")
            put(filter, "arm64")
            put(token, "private-token")
            put(UpdatePreferenceKeys.SearchSources, "xiaomi,vivo")
            put(favorite, favoriteJson)
        }
        val file = SettingsBackupRepositoryImpl(old).export()
        assertFalse(file.contains("private-token"))
        val local = BackupMemoryPreferences().apply { put(UpdatePreferenceKeys.SearchSources, "oppo") }
        val repository = SettingsBackupRepositoryImpl(local)
        assertEquals(SettingsBackupPreview(3, 1), repository.preview(file))
        assertEquals(3, repository.restore(file, replaceConflicts = false))
        assertEquals(favoriteJson, local.read(favorite))
        assertEquals("https://github.com/example/app", local.read(subscription))
        assertEquals("arm64", local.read(filter))
        assertEquals("oppo", local.read(UpdatePreferenceKeys.SearchSources))
        assertEquals(1, repository.restore(file, replaceConflicts = true))
        assertEquals("xiaomi,vivo", local.read(UpdatePreferenceKeys.SearchSources))
    }

    @Test
    fun invalidKeysAreRejectedBeforeAnySettingsChange() = runTest {
        val local = BackupMemoryPreferences()
        val repository = SettingsBackupRepositoryImpl(local)
        assertFails {
            repository.restore("""{"version":1,"settings":{"update_preferences":{"search_sources":"xiaomi"},"features":{"github_pat":"fake"}}}""", true)
        }
        assertEquals(null, local.read(UpdatePreferenceKeys.SearchSources))
    }
}

private class BackupMemoryPreferences : BackupPreferencesDataSource {
    private val strings = mutableMapOf<StringPreferenceKey, String>()
    override fun observe(key: StringPreferenceKey): Flow<String?> = flowOf(strings[key])
    override fun observe(key: BooleanPreferenceKey): Flow<Boolean> = flowOf(key.default)
    override suspend fun snapshot(namespace: String): Map<String, String> = strings.entries
        .filter { it.key.namespace == namespace }.associate { it.key.name to it.value }

    override suspend fun update(namespace: String, changes: PreferenceChanges) {
        changes.requireNamespace(namespace)
        changes.strings.forEach { (key, value) ->
            if (value == null) strings.remove(key) else strings[key] = value
        }
    }
}
