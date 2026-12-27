package com.app.market.data.repository

import com.app.market.data.local.BackupPreferencesDataSource
import com.app.market.data.local.PreferenceChanges
import com.app.market.data.local.StringPreferenceKey
import com.app.market.data.remote.releases.ReleaseApi
import com.app.market.data.remote.releases.parseReleaseRepository
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.InstalledRepoHintsRepository
import com.app.market.domain.repository.ReleaseAssociation
import com.app.market.domain.repository.ReleaseAssociations
import com.app.market.domain.repository.ReleaseSubscriptionReport
import com.app.market.domain.repository.ReleaseSubscriptionStatus
import com.app.market.domain.repository.SuggestedReleaseAssociation

/** 列出、诊断并解除 GitHub / GitLab 的包名到发布仓库关联。 */
internal class ReleaseAssociationsRepository(
    private val api: ReleaseApi,
    private val cpuArchitecture: String,
    private val preferences: BackupPreferencesDataSource,
    private val hints: InstalledRepoHintsRepository? = null,
) : ReleaseAssociations {
    override val canDiscoverSuggestions: Boolean get() = hints?.supported == true

    override suspend fun all(): List<ReleaseAssociation> = preferences.snapshot(Associations).mapNotNull { (key, link) ->
        val source = AppSource.fromToken(key.substringBefore('.')) ?: return@mapNotNull null
        val packageName = key.substringAfter('.')
        val repository = parseReleaseRepository(source, link)?.link ?: return@mapNotNull null
        if (packageName.isBlank()) null else ReleaseAssociation(packageName, repository)
    }.sortedBy { it.packageName }

    override suspend fun discoverSuggestions(): List<SuggestedReleaseAssociation> {
        val scanner = hints ?: return emptyList()
        if (!scanner.supported) return emptyList()
        val existingPackages = all().mapTo(HashSet()) { it.packageName.lowercase() }
        return scanner.discover().filterNot { it.packageName.lowercase() in existingPackages }
    }

    override suspend fun add(packageName: String, repository: String) {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return
        val ref = parseRepository(repository) ?: return
        preferences.update(
            Associations,
            PreferenceChanges(strings = mapOf(StringPreferenceKey(Associations, "${ref.source.token}.$pkg") to ref.link)),
        )
    }

    override suspend fun remove(packageName: String, repository: String) {
        parseRepository(repository)?.let { removeAssociation(packageName, it) }
    }

    override suspend fun diagnose(association: ReleaseAssociation): ReleaseSubscriptionReport {
        val ref = parseRepository(association.repository)
            ?: return ReleaseSubscriptionReport(ReleaseSubscriptionStatus.NOT_FOUND)
        try {
            val state = api.repositoryState(ref) ?: return ReleaseSubscriptionReport(ReleaseSubscriptionStatus.NOT_FOUND)
            val moved = state.currentPath.takeIf { it != ref.path }.orEmpty()
            if (state.archived) return ReleaseSubscriptionReport(ReleaseSubscriptionStatus.ARCHIVED, moved)
            // 迁移后的发布在仓库新路径下，按新路径查最新发布。
            val current = if (moved.isBlank()) ref else com.app.market.data.remote.releases.ReleaseRepositoryRef(ref.source, moved)
            val release = api.latest(current, includePrereleases = true)
                ?: return ReleaseSubscriptionReport(ReleaseSubscriptionStatus.NO_MATCHING_APK, moved)
            val installable = preferredReleaseAssets(release.assets, cpuArchitecture).isNotEmpty()
            return ReleaseSubscriptionReport(
                if (installable) ReleaseSubscriptionStatus.OK else ReleaseSubscriptionStatus.NO_MATCHING_APK, moved,
            )
        } catch (error: MarketException) {
            val message = error.message.orEmpty()
            val status = when {
                message.contains("上限") -> ReleaseSubscriptionStatus.RATE_LIMITED
                message.contains("已失效") -> ReleaseSubscriptionStatus.NOT_FOUND
                else -> ReleaseSubscriptionStatus.FAILED
            }
            return ReleaseSubscriptionReport(status)
        }
    }

    override suspend fun moveTo(association: ReleaseAssociation, repository: String) {
        val next = parseRepository(repository) ?: return
        val previous = parseRepository(association.repository) ?: return
        val packageName = association.packageName
        val from = "${previous.source.token}.${previous.path}#"
        val to = "${next.source.token}.${next.path}#"
        // 渠道按包名保存，与仓库路径无关；文件名规则跟随仓库，需要复制到新地址。
        val copied = if (from == to) emptyMap() else preferences.snapshot(Filters)
            .filterKeys { it == from + packageName || it == from + packageName + ExcludeSuffix }
            .mapKeys { (key, _) -> StringPreferenceKey(Filters, to + key.removePrefix(from)) }
        // 渠道按包名保存，与仓库路径无关；迁移时保留，仅解除订阅时才清除。
        val channel = StringPreferenceKey(Channels, "${previous.source.token}.$packageName")
        val channelValue = preferences.read(channel)
        removeAssociation(packageName, previous)
        if (channelValue != null) preferences.update(Channels, PreferenceChanges(strings = mapOf(channel to channelValue)))
        preferences.update(Associations, PreferenceChanges(strings = mapOf(
            StringPreferenceKey(Associations, "${next.source.token}.$packageName") to next.link,
        )))
        if (copied.isNotEmpty()) preferences.update(Filters, PreferenceChanges(strings = copied))
    }

    private suspend fun removeAssociation(packageName: String, ref: com.app.market.data.remote.releases.ReleaseRepositoryRef) {
        val prefix = "${ref.source.token}.${ref.path}#"
        val ownerKey = StringPreferenceKey(Filters, prefix + "owner")
        val ownersKey = StringPreferenceKey(Filters, prefix + "owners")
        val owners = preferences.read(ownersKey)?.lines()?.filter { it.isNotBlank() }
            ?: listOfNotNull(preferences.read(ownerKey))
        val remaining = owners.filterNot { it == packageName }
        preferences.update(Filters, PreferenceChanges(strings = mapOf(
            StringPreferenceKey(Filters, prefix + packageName) to null,
            StringPreferenceKey(Filters, prefix + packageName + ExcludeSuffix) to null,
            ownerKey to remaining.lastOrNull(),
            ownersKey to remaining.joinToString("\n").ifEmpty { null },
        )))
        preferences.update(Channels, PreferenceChanges(strings = mapOf(
            StringPreferenceKey(Channels, "${ref.source.token}.$packageName") to null,
        )))
        preferences.update(Associations, PreferenceChanges(strings = mapOf(
            StringPreferenceKey(Associations, "${ref.source.token}.$packageName") to null,
        )))
    }

    private fun parseRepository(url: String) =
        parseReleaseRepository(AppSource.GITHUB, url) ?: parseReleaseRepository(AppSource.GITLAB, url)

    private companion object {
        const val Associations = "release_sources"
        const val Filters = "release_asset_filters"
        const val Channels = "release_channels"
        const val ExcludeSuffix = "!exclude"
    }
}
