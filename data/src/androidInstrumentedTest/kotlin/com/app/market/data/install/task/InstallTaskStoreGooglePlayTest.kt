package com.app.market.data.install.task

import com.app.market.data.local.BooleanPreferenceKey
import com.app.market.data.local.PreferenceChanges
import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.local.StringPreferenceKey
import com.app.market.domain.model.download.GooglePlayDeviceSnapshot
import com.app.market.domain.model.install.InstallArtifact
import com.app.market.domain.model.install.InstallRequest
import com.app.market.domain.model.install.InstallSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstallTaskStoreGooglePlayTest {
    @Test
    fun restoresLogicalSourcesWithoutCredentials() = runBlocking {
        val preferences = MemoryPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val snapshot = com.app.market.data.remote.google.desktopGooglePlaySnapshot()
            val sources = listOf(
                InstallSource.GooglePlay("example.app", 4_294_967_297L, 1, "", snapshot),
                InstallSource.GooglePlay("example.app", 4_294_967_297L, 1, "config.arm64_v8a"),
            )
            val request = InstallRequest(
                id = "task", packageName = "example.app", displayName = "Example",
                versionName = "1", versionCode = 4_294_967_297L,
                artifacts = sources.mapIndexed { index, source -> InstallArtifact("$index.apk", source) },
            )
            InstallTaskStore(preferences, scope).put(InstallTaskRecord("task", 1L, request, true))
            val persisted = withTimeout(2_000) { preferences.written.await() }
            val artifacts = JSONArray(persisted).getJSONObject(0).getJSONObject("request").getJSONArray("artifacts")
            for (index in 0 until artifacts.length()) {
                val json = artifacts.getJSONObject(index)
                assertEquals("googlePlay", json.getString("sourceType"))
                assertFalse(json.has("url"))
                assertFalse(json.has("headers"))
                assertFalse(json.has("cookie"))
                assertFalse(json.has("token"))
            }
            val snapshotJson = artifacts.getJSONObject(0).getJSONObject("deviceSnapshot")
            assertEquals(
                setOf("schemaVersion", "properties", "locale"),
                snapshotJson.keys().asSequence().toSet(),
            )
            assertEquals(2, snapshotJson.getInt("schemaVersion"))
            assertEquals(snapshot.properties, snapshotJson.getJSONObject("properties").let { properties ->
                properties.keys().asSequence().associateWith { properties.getString(it) }
            })
            assertFalse(artifacts.getJSONObject(1).has("deviceSnapshot"))
            val restored = InstallTaskStore(preferences, scope).all().single()
            assertEquals(sources, restored.request.artifacts.map { it.source })

            preferences.value.value = JSONArray(persisted).let { root ->
                root.getJSONObject(0).getJSONObject("request").getJSONArray("artifacts")
                    .getJSONObject(0).remove("deviceSnapshot")
                root.toString()
            }
            val legacySources = InstallTaskStore(preferences, scope).all().single().request.artifacts.map { it.source }
            assertEquals(listOf(sources[0].copy(deviceSnapshot = null), sources[1]), legacySources)

            preferences.value.value = JSONArray(persisted).let { root ->
                root.getJSONObject(0).getJSONObject("request").getJSONArray("artifacts")
                    .getJSONObject(0).put("deviceSnapshot", org.json.JSONObject().put("schemaVersion", 1))
                root.toString()
            }
            assertEquals(null, (InstallTaskStore(preferences, scope).all().single().request.artifacts[0].source as InstallSource.GooglePlay).deviceSnapshot)

            snapshotJson.getJSONObject("properties").put("token", "secret")
            preferences.value.value = JSONArray(persisted).let { root ->
                root.getJSONObject(0).getJSONObject("request").getJSONArray("artifacts")
                    .getJSONObject(0).put("deviceSnapshot", snapshotJson)
                root.toString()
            }
            assertTrue(InstallTaskStore(preferences, scope).all().isEmpty())
            snapshotJson.getJSONObject("properties").remove("token")
            snapshotJson.put("schemaVersion", 3)
            preferences.value.value = JSONArray(persisted).let { root ->
                root.getJSONObject(0).getJSONObject("request").getJSONArray("artifacts")
                    .getJSONObject(0).put("deviceSnapshot", snapshotJson)
                root.toString()
            }
            assertTrue(InstallTaskStore(preferences, scope).all().isEmpty())

            snapshotJson.put("schemaVersion", 2)
            snapshotJson.getJSONObject("properties").remove("Build.MODEL")
            preferences.value.value = JSONArray(persisted).let { root ->
                root.getJSONObject(0).getJSONObject("request").getJSONArray("artifacts")
                    .getJSONObject(0).put("deviceSnapshot", snapshotJson)
                root.toString()
            }
            assertTrue(InstallTaskStore(preferences, scope).all().isEmpty())

            snapshotJson.getJSONObject("properties").put("Build.MODEL", snapshot.properties.getValue("Build.MODEL"))
            artifacts.getJSONObject(1).remove("offerType")
            preferences.value.value = JSONArray(persisted).let { root ->
                root.getJSONObject(0).getJSONObject("request").put("artifacts", artifacts)
                root.toString()
            }
            assertTrue(InstallTaskStore(preferences, scope).all().isEmpty())
        } finally {
            scope.cancel()
        }
    }

    private class MemoryPreferences : PreferencesDataSource {
        val value = MutableStateFlow<String?>(null)
        val written = CompletableDeferred<String>()

        override fun observe(key: StringPreferenceKey): Flow<String?> = value
        override fun observe(key: BooleanPreferenceKey): Flow<Boolean> = MutableStateFlow(key.default)
        override suspend fun update(namespace: String, changes: PreferenceChanges) {
            changes.strings.values.firstOrNull()?.let {
                value.value = it
                written.complete(it)
            }
        }
    }
}
