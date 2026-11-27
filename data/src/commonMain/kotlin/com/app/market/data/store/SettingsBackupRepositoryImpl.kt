package com.app.market.data.store

import com.app.market.data.local.PreferenceChanges
import com.app.market.data.local.BackupPreferencesDataSource
import com.app.market.data.local.StringPreferenceKey
import com.app.market.data.local.preferences.UpdatePreferenceKeys
import com.app.market.data.remote.releases.parseReleaseRepository
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.update.UpdateSources
import com.app.market.domain.repository.SettingsBackupMaxBytes
import com.app.market.domain.repository.SettingsBackupPreview
import com.app.market.domain.repository.SettingsBackupRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class SettingsBackupRepositoryImpl(private val preferences: BackupPreferencesDataSource) : SettingsBackupRepository {
    private val lock = Mutex()

    override suspend fun export(): String = lock.withLock {
        val entries = Namespaces.associateWith { namespace ->
            preferences.snapshot(namespace).filter { (key, value) -> valid(namespace, key, value) }.toSortedMap()
        }.filterValues { it.isNotEmpty() }
        BackupJson.encodeToString(Backup(FormatVersion, entries)).also(::requireValidSize)
    }

    override suspend fun preview(text: String): SettingsBackupPreview = lock.withLock {
        val plan = plan(decode(text))
        SettingsBackupPreview(plan.count { it.before == null }, plan.count { it.before != null })
    }

    override suspend fun restore(text: String, replaceConflicts: Boolean): Int = lock.withLock {
        val changes = plan(decode(text)).filter { replaceConflicts || it.before == null }
        val committed = mutableListOf<List<Change>>()
        try {
            // 每个命名空间原子写入。跨文件写入失败时撤销已写入的部分。
            withContext(NonCancellable) {
                for ((namespace, batch) in changes.groupBy { it.key.namespace }) {
                    preferences.update(namespace, PreferenceChanges(strings = batch.associate { it.key to it.after }))
                    committed += batch
                }
            }
        } catch (failure: Exception) {
            withContext(NonCancellable) {
                for (batch in committed.asReversed()) {
                    val namespace = batch.first().key.namespace
                    val current = preferences.snapshot(namespace)
                    val rollback = batch.filter { current[it.key.name] == it.after }.associate { it.key to it.before }
                    runCatching { preferences.update(namespace, PreferenceChanges(strings = rollback)) }
                        .onFailure(failure::addSuppressed)
                }
            }
            throw failure
        }
        changes.size
    }

    private suspend fun plan(backup: Backup): List<Change> = buildList {
        for ((namespace, entries) in backup.settings) {
            val previous = preferences.snapshot(namespace)
            for ((name, value) in entries) {
                val old = previous[name]
                if (old != value) add(Change(StringPreferenceKey(namespace, name), old, value))
            }
        }
    }

    private fun decode(text: String): Backup {
        requireValidSize(text)
        val backup = BackupJson.decodeFromString<Backup>(text)
        require(backup.version == FormatVersion)
        require(backup.settings.all { (namespace, entries) ->
            namespace in Namespaces && entries.all { (key, value) -> valid(namespace, key, value) }
        })
        return backup
    }

    private fun requireValidSize(text: String) {
        require(text.length <= SettingsBackupMaxBytes && text.encodeToByteArray().size <= SettingsBackupMaxBytes)
    }

    private fun valid(namespace: String, key: String, value: String): Boolean = when (namespace) {
        UpdatePreferenceKeys.SearchSources.namespace -> when (key) {
            UpdatePreferenceKeys.SearchSources.name -> sourceList(value, AppSource.entries)
            UpdatePreferenceKeys.UpdateSource.name -> sourceList(value, UpdateSources) && ',' !in value
            UpdatePreferenceKeys.PermanentIgnores.name, UpdatePreferenceKeys.OnceIgnores.name -> validIgnoreList(value)
            else -> false
        }
        "features" -> when (key) {
            "aggregate_sources" -> sourceList(value, UpdateSources)
            "preferred_update_sources" -> value.isEmpty() || value.split(',').all { entry ->
                PackageName.matches(entry.substringBefore('=')) && AppSource.fromToken(entry.substringAfter('=', "")) in UpdateSources
            }
            else -> false
        }
        "release_sources" -> {
            val source = AppSource.fromToken(key.substringBefore('.'))
            source != null && PackageName.matches(key.substringAfter('.', "")) && parseReleaseRepository(source, value)?.link == value
        }
        "release_asset_filters" -> {
            val source = AppSource.fromToken(key.substringBefore('.'))
            val path = key.substringAfter('.', "").substringBefore('#')
            source != null && parseReleaseRepository(source, path)?.path == path && when (val owner = key.substringAfter('#', "")) {
                "owner" -> PackageName.matches(value)
                "owners" -> value.lines().all(PackageName::matches)
                else -> PackageName.matches(owner.removeSuffix("!exclude")) && value.isNotBlank() && value.none(Char::isISOControl)
            }
        }
        "favorites" -> key == "apps" && validFavorites(value)
        "release_channels" -> key.substringBefore('.') in setOf("github", "gitlab") &&
            PackageName.matches(key.substringAfter('.', "")) && value in setOf("stable", "prerelease")
        else -> false
    }

    private fun sourceList(value: String, options: Collection<AppSource>): Boolean =
        value.split(',').all { token -> AppSource.fromToken(token) in options }

    private fun validIgnoreList(value: String): Boolean {
        val items = runCatching { BackupJson.parseToJsonElement(value) as? JsonArray }.getOrNull() ?: return false
        return items.all { item ->
            val fields = item as? JsonObject ?: return@all false
            val packageName = fields["packageName"] as? JsonPrimitive ?: return@all false
            packageName.isString && PackageName.matches(packageName.content) &&
                fields.all { (key, field) -> key in IgnoreFields && field is JsonPrimitive } &&
                (fields["icon"] as? JsonPrimitive)?.content.orEmpty().let { it.isEmpty() || it.startsWith("https://") || it.startsWith("http://") }
        }
    }

    private fun validFavorites(value: String): Boolean {
        val items = runCatching { BackupJson.parseToJsonElement(value) as? JsonArray }.getOrNull() ?: return false
        return items.size <= 500 && items.all { item ->
            val fields = item as? JsonObject ?: return@all false
            val packageName = fields["packageName"] as? JsonPrimitive
            val appId = (fields["appId"] as? JsonPrimitive)?.content?.toLongOrNull()
            val link = (fields["openLink"] as? JsonPrimitive)?.content.orEmpty()
            packageName != null && packageName.isString && PackageName.matches(packageName.content) &&
                appId != null && appId > 0 && AppSource.fromToken((fields["source"] as? JsonPrimitive)?.content) != null &&
                (link.isEmpty() || link.startsWith("https://")) && fields.keys.all { it in FavoriteFields }
        }
    }

    @Serializable
    private data class Backup(val version: Int, val settings: Map<String, Map<String, String>>)

    private data class Change(val key: StringPreferenceKey, val before: String?, val after: String)

    private companion object {
        const val FormatVersion = 1
        val BackupJson = Json { prettyPrint = true }
        val Namespaces = setOf(UpdatePreferenceKeys.SearchSources.namespace, "features", "release_sources", "release_asset_filters", "release_channels", "favorites")
        val PackageName = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")
        val IgnoreFields = setOf("appId", "packageName", "displayName", "versionName", "versionCode", "icon", "isSystemApp", "source")
        val FavoriteFields = setOf("appId", "packageName", "displayName", "icon", "source", "openLink", "addedAt")
    }
}
