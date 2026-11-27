package com.app.market.data.repository

import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.local.PreferenceChanges
import com.app.market.data.local.StringPreferenceKey
import com.app.market.data.local.cache.AppDetailSnapshot
import com.app.market.data.local.cache.GithubReadmeSnapshot
import com.app.market.data.local.cache.GithubReleasePageSnapshot
import com.app.market.data.local.cache.NoPageContentStore
import com.app.market.data.local.cache.PageContentStore
import com.app.market.data.local.cache.bestEffortPageCache
import com.app.market.data.local.cache.pageContentKey
import com.app.market.data.local.cache.readPage
import com.app.market.data.local.cache.writePage
import com.app.market.data.remote.fdroid.fdroidStableId
import com.app.market.data.remote.releases.ReleaseApi
import com.app.market.data.remote.releases.ReleaseApkInspector
import com.app.market.data.remote.releases.GithubReleaseEntry
import com.app.market.data.remote.releases.ReleaseAsset
import com.app.market.data.remote.releases.ReleaseRepositoryRef
import com.app.market.data.remote.releases.parseReleaseRepository
import com.app.market.data.store.IncludePrereleaseUpdatesKey
import com.app.market.domain.exception.MarketException
import com.app.market.domain.exception.ReleaseAssetFilterException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.GithubApkAsset
import com.app.market.domain.model.market.GithubApkAvailability
import com.app.market.domain.model.market.GithubApkStatus
import com.app.market.domain.model.market.GithubReadme
import com.app.market.domain.model.market.GithubRelease
import com.app.market.domain.model.market.GithubReleasePage
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateResult
import com.app.market.domain.model.update.ManualUpdateStatus
import com.app.market.domain.model.update.isPrereleaseVersion
import com.app.market.domain.repository.GithubRepository
import com.app.market.domain.repository.InstalledPackagesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import com.app.market.domain.repository.ReleaseChannel
import com.app.market.domain.repository.ReleaseRules
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** Public release sources; package/repository associations survive process death. */
internal class ReleaseSourceRepository(
    private val api: ReleaseApi,
    private val inspector: ReleaseApkInspector,
    private val preferences: PreferencesDataSource,
    private val installed: InstalledPackagesRepository,
    private val cpuArchitecture: String = "arm64-v8a,armeabi-v7a",
    private val mirror: com.app.market.data.remote.releases.GithubReleaseMirror? = null,
    private val pageContentStore: PageContentStore = NoPageContentStore,
) : GithubRepository {
    private data class Resolved(
        val detail: AppDetail,
        val asset: ReleaseAsset,
        val fetchedAt: Long,
        val cacheKey: CacheKey,
        val anonymousGithub: Boolean,
    )
    private val mutex = Mutex()
    private val filterMutex = Mutex()
    private data class CacheKey(val ref: ReleaseRepositoryRef, val prereleases: Boolean, val packageName: String?, val filter: String, val exclude: String = "")
    private val cache = mutableMapOf<CacheKey, Resolved>()
    private val refsById = mutableMapOf<Pair<AppSource, Long>, ReleaseRepositoryRef>()
    private val rankingChecks = Semaphore(2)
    private val rankingAvailability = LinkedHashMap<String, Pair<Long, GithubApkStatus>>()

    suspend fun githubApkStatus(url: String): GithubApkStatus {
        val ref = parseReleaseRepository(AppSource.GITHUB, url) ?: return GithubApkStatus(GithubApkAvailability.UNKNOWN)
        val key = ref.path.lowercase()
        return rankingChecks.withPermit {
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            mutex.withLock { rankingAvailability[key] }?.takeIf { now - it.first < 15 * 60_000 }?.let { return@withPermit it.second }
            val release = try {
                api.latestGithubRelease(ref)
            } catch (error: MarketException) {
                // 额度耗尽不是仓库本身的状态：短期缓存，避免每行重复撞限流。
                if (!error.message.orEmpty().contains("上限")) throw error
                GithubApkStatus(GithubApkAvailability.UNKNOWN, rateLimited = true).also { status ->
                    mutex.withLock { rankingAvailability[key] = now to status }
                }.let { return@withPermit it }
            }
            val available = release != null && preferredReleaseAssets(release.assets, cpuArchitecture).isNotEmpty()
            val status = GithubApkStatus(
                if (available) GithubApkAvailability.AVAILABLE else GithubApkAvailability.UNAVAILABLE,
                release?.release?.publishedAt?.substringBefore('T').orEmpty(),
            )
            mutex.withLock {
                rankingAvailability.remove(key)
                if (rankingAvailability.size >= 256) rankingAvailability.remove(rankingAvailability.keys.first())
                rankingAvailability[key] = now to status
            }
            status
        }
    }

    suspend fun search(source: AppSource, keyword: String, page: Int): SearchPage {
        if (keyword.isBlank()) return SearchPage(emptyList(), false)
        val direct = parseReleaseRepository(source, keyword)
        if (keyword.trim().contains("://") && direct == null) throw MarketException("请填写该来源的公开仓库链接")
        val (refs, hasMore) = if (direct != null) {
            if (page > 0) return SearchPage(emptyList(), false)
            listOf(direct) to false
        } else api.search(source, keyword, page)
        val results = parallel(refs) { ref -> resolve(ref) }
        val apps = refs.zip(results).flatMap { (ref, result) ->
            val resolved = result.getOrNull()
            when {
                resolved != null -> listOf(resolved.detail.app)
                result.isSuccess || result.exceptionOrNull() is ReleaseAssetFilterException -> filterRecoveryApps(ref)
                else -> emptyList()
            }
        }
        if (apps.isEmpty()) results.firstOrNull { it.isFailure }?.getOrThrow()
        if (direct != null && apps.isEmpty()) throw MarketException("该仓库没有符合当前设置的 APK Release")
        return SearchPage(apps, hasMore)
    }

    private suspend fun filterRecoveryApps(ref: ReleaseRepositoryRef): List<MarketAppInfo> {
        val owners = preferences.read(filterOwnersKey(ref))?.lines()?.filter { it.isNotBlank() }
            ?: listOfNotNull(preferences.read(filterOwnerKey(ref)))
        return owners.distinct().map { packageName ->
            val appId = fdroidStableId(ref.link + "#" + packageName)
            mutex.withLock { refsById[ref.source to appId] = ref }
            MarketAppInfo(
                appId = appId, packageName = packageName,
                displayName = ref.path.substringAfterLast('/') + " ($packageName)",
                publisherName = ref.path.substringBeforeLast('/'), versionName = "", versionCode = 0,
                icon = "", apkSize = 0, ratingScore = 0.0, changeLog = "", openLink = ref.link, source = ref.source,
            )
        }
    }

    suspend fun githubRepositoryDetail(repositoryUrl: String): AppDetail {
        val ref = parseReleaseRepository(AppSource.GITHUB, repositoryUrl)
            ?: throw MarketException("Invalid GitHub repository")
        val app = resolve(ref)?.detail?.app ?: throw MarketException("请先确认该仓库有符合当前设置的 APK Release")
        return appDetail(AppSource.GITHUB, app.appId, app.packageName)
    }

    suspend fun cachedGithubDetail(appId: Long, packageName: String): AppDetail? {
        val key = bestEffortPageCache {
            val ref = detailRef(AppSource.GITHUB, appId, packageName) ?: return@bestEffortPageCache null
            val installedVersion = installed.installedPackage(packageName)?.versionName.orEmpty()
            val includePrereleases = preferences.read(IncludePrereleaseUpdatesKey) || isPrereleaseVersion(installedVersion)
            CacheKey(ref, includePrereleases, packageName, preferences.read(filterKey(ref, packageName)).orEmpty())
        } ?: return null
        val detail = pageContentStore.readPage<AppDetailSnapshot>(detailKey(key))?.restore() ?: return null
        if (detail.app.source != AppSource.GITHUB || detail.app.packageName != packageName) return null
        return detail.copy(app = detail.app.copy(openLink = key.ref.link))
    }

    suspend fun appDetail(source: AppSource, appId: Long, packageName: String): AppDetail {
        val ref = detailRef(source, appId, packageName)
            ?: throw MarketException("请先搜索应用或仓库链接以建立来源关联")
        val installedVersion = installed.installedPackage(packageName)?.versionName.orEmpty()
        val resolved = resolve(ref, expectedPackage = packageName, installedVersion = installedVersion)
            ?: throw MarketException("该仓库没有对应应用的 APK")
        preferences.put(associationKey(source, packageName), ref.link)
        if (resolved.anonymousGithub) {
            pageContentStore.writePage(detailKey(resolved.cacheKey), AppDetailSnapshot(resolved.detail))
        }
        return resolved.detail
    }

    private suspend fun detailRef(source: AppSource, appId: Long, packageName: String): ReleaseRepositoryRef? =
        mutex.withLock { refsById[source to appId] } ?: storedRef(source, packageName)

    private fun detailKey(key: CacheKey): String = pageContentKey(
        "github-detail", key.ref.path.lowercase(), key.packageName, key.prereleases.toString(), key.filter, cpuArchitecture,
    )

    suspend fun assetFilter(app: MarketAppInfo): String = rules(app).include

    /** 仅调整「文件名包含」，保留已有的排除规则与渠道。 */
    suspend fun setAssetFilter(app: MarketAppInfo, filter: String) {
        val current = rules(app)
        setRules(app, current.copy(include = filter))
    }

    override suspend fun releaseRules(app: MarketAppInfo): ReleaseRules = rules(app)

    override suspend fun setReleaseRules(app: MarketAppInfo, rules: ReleaseRules) = setRules(app, rules)

    suspend fun rules(app: MarketAppInfo): ReleaseRules {
        val ref = parseReleaseRepository(app.source, app.openLink) ?: storedRef(app.source, app.packageName)
            ?: return ReleaseRules()
        return ReleaseRules(
            include = preferences.read(filterKey(ref, app.packageName)).orEmpty(),
            exclude = preferences.read(excludeKey(ref, app.packageName)).orEmpty(),
            channel = ReleaseChannel.fromToken(preferences.read(channelKey(app.source, app.packageName))),
        )
    }

    suspend fun setRules(app: MarketAppInfo, rules: ReleaseRules) {
        val ref = parseReleaseRepository(app.source, app.openLink) ?: storedRef(app.source, app.packageName)
            ?: throw MarketException("应用仓库关联已失效，请重新搜索")
        val include = rules.include.trim().ifEmpty { null }
        val exclude = rules.exclude.trim().ifBlank { null }
        // 只要有任一规则（包含、排除或渠道），就把包名登记为该仓库的规则归属，供仓库检索和更新检查找到它。
        val tracked = include != null || exclude != null || rules.channel != ReleaseChannel.SYSTEM
        filterMutex.withLock {
            val ownerKey = filterOwnerKey(ref)
            val ownersKey = filterOwnersKey(ref)
            val owners = preferences.read(ownersKey)?.lines()?.filter { it.isNotBlank() }
                ?: listOfNotNull(preferences.read(ownerKey))
            val updated = owners.filterNot { it == app.packageName } + listOfNotNull(app.packageName.takeIf { tracked })
            preferences.update("release_asset_filters", PreferenceChanges(strings = mapOf(
                filterKey(ref, app.packageName) to include,
                excludeKey(ref, app.packageName) to exclude,
                ownerKey to updated.lastOrNull(),
                ownersKey to updated.joinToString("\n").ifEmpty { null },
            )))
        }
        preferences.update("release_channels", PreferenceChanges(strings = mapOf(
            channelKey(app.source, app.packageName) to rules.channel.token.takeIf { it != ReleaseChannel.SYSTEM.token },
        )))
        preferences.put(associationKey(app.source, app.packageName), ref.link)
        mutex.withLock { cache.keys.removeAll { it.ref == ref && it.packageName == app.packageName } }
    }

    override suspend fun cachedReadme(app: MarketAppInfo): GithubReadme? {
        val ref = bestEffortPageCache { githubRef(app) } ?: return null
        return pageContentStore.readPage<GithubReadmeSnapshot>(readmeKey(ref))?.restore()
    }

    override suspend fun readme(app: MarketAppInfo): GithubReadme? {
        val ref = githubRef(app)
        val response = api.githubReadme(ref) ?: return null
        return response.content.also { readme ->
            if (response.anonymous) pageContentStore.writePage(readmeKey(ref), GithubReadmeSnapshot(readme))
        }
    }

    override suspend fun cachedReleases(app: MarketAppInfo, page: Int): GithubReleasePage? {
        if (page !in 0 until Int.MAX_VALUE - 1) return null
        val key = bestEffortPageCache {
            val ref = githubRef(app)
            val filter = preferences.read(filterKey(ref, app.packageName)).orEmpty()
            releasesKey(ref, app.packageName, page, filter)
        } ?: return null
        return pageContentStore.readPage<GithubReleasePageSnapshot>(key)?.restore()
    }

    override suspend fun releases(app: MarketAppInfo, page: Int): GithubReleasePage {
        val ref = githubRef(app)
        val response = api.githubReleases(ref, page)
        val filter = preferences.read(filterKey(ref, app.packageName)).orEmpty()
        val exclude = preferences.read(excludeKey(ref, app.packageName)).orEmpty()
        val result = response.content
        return GithubReleasePage(
            result.entries.map { entry ->
                val available = preferredReleaseAssets(entry.assets, cpuArchitecture)
                entry.release.copy(
                    hasApk = historyCandidates(entry, filter, exclude).isNotEmpty(),
                    apkAssets = available.distinctBy { it.name }.map { GithubApkAsset(it.name, it.size) },
                )
            },
            result.nextPage,
        ).also { releasePage ->
            if (response.anonymous) {
                val key = releasesKey(ref, app.packageName, page, filter)
                pageContentStore.writePage(key, GithubReleasePageSnapshot(releasePage))
            }
        }
    }

    private fun readmeKey(ref: ReleaseRepositoryRef): String =
        pageContentKey("github-readme", ref.path.lowercase())

    private fun releasesKey(ref: ReleaseRepositoryRef, packageName: String, page: Int, filter: String): String =
        pageContentKey("github-releases", ref.path.lowercase(), packageName, page.toString(), filter, cpuArchitecture)

    override suspend fun downloadMeta(app: MarketAppInfo, release: GithubRelease, assetName: String?): DownloadMeta {
        val ref = githubRef(app)
        val entry = api.githubRelease(ref, release.id)
            ?.takeIf { it.release.id == release.id && it.release.tagName == release.tagName }
            ?: throw MarketException("所选 GitHub 发布已变化，请刷新发布列表")
        val filter = preferences.read(filterKey(ref, app.packageName)).orEmpty()
        val exclude = preferences.read(excludeKey(ref, app.packageName)).orEmpty()
        val candidates = if (assetName == null) historyCandidates(entry, filter, exclude)
            else preferredReleaseAssets(entry.assets, cpuArchitecture).filter { it.name == assetName }
        if (assetName == null && candidates.isEmpty() && filter.isNotEmpty()) throw ReleaseAssetFilterException()
        var inspectionFailure: Exception? = null
        var inspected = false
        val supportedAbis = cpuArchitecture.split(',').map { normalizeNativeAbi(it.trim()) }.toSet()
        for (asset in candidates) {
            val url = mirror?.map(asset.url) ?: asset.url
            val identity = try {
                inspector.inspectWithAbis(url, asset.size)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (inspectionFailure == null) inspectionFailure = error
                continue
            }
            inspected = true
            val abis = identity.nativeAbis ?: continue
            if (identity.packageName != app.packageName || identity.versionCode <= 0 || identity.isSplit ||
                !matchesReleaseVersion(entry.release.tagName, identity.versionName) ||
                (abis.isNotEmpty() && abis.none { normalizeNativeAbi(it) in supportedAbis })
            ) continue
            val size = identity.size.takeIf { it > 0 } ?: asset.size
            return DownloadMeta(
                appId = app.appId, packageName = app.packageName, displayName = app.displayName,
                versionName = identity.versionName, versionCode = identity.versionCode, url = url, size = size,
                parts = listOf(DownloadPart(asset.name, "base", url, size, asset.sha256)), icon = app.icon,
                changeLog = entry.release.notes, source = AppSource.GITHUB, abis = abis.toList(),
            )
        }
        if (!inspected && inspectionFailure != null) throw MarketException("所选 GitHub 发布的 APK 核验失败", inspectionFailure)
        throw MarketException("所选 GitHub 发布没有通过包名、版本和架构核验的 APK")
    }

    private suspend fun githubRef(app: MarketAppInfo): ReleaseRepositoryRef {
        require(app.source == AppSource.GITHUB)
        return parseReleaseRepository(app.source, app.openLink) ?: storedRef(app.source, app.packageName)
            ?: throw MarketException("应用仓库关联已失效，请重新搜索")
    }

    private fun historyCandidates(entry: GithubReleaseEntry, include: String, exclude: String): List<ReleaseAsset> =
        preferredReleaseAssets(entry.assets, cpuArchitecture).filter { matchesRules(it.name, include, exclude) }

    /** 文件名须包含 include 且不含 exclude；两者都按子串匹配并忽略大小写。 */
    private fun matchesRules(name: String, include: String, exclude: String): Boolean =
        (include.isEmpty() || name.contains(include, ignoreCase = true)) &&
            (exclude.isEmpty() || !name.contains(exclude, ignoreCase = true))

    suspend fun downloadMeta(source: AppSource, app: MarketAppInfo): DownloadMeta {
        val ref = parseReleaseRepository(source, app.openLink) ?: storedRef(source, app.packageName)
            ?: throw MarketException("应用仓库关联已失效，请重新搜索")
        val installedVersion = app.installedVersionName.ifBlank { installed.installedPackage(app.packageName)?.versionName.orEmpty() }
        val resolved = resolve(ref, expectedPackage = app.packageName, installedVersion = installedVersion) ?: throw MarketException("该仓库没有对应应用的 APK")
        if (resolved.detail.app.versionCode != app.versionCode) throw MarketException("Release 版本已变化，请刷新应用详情")
        preferences.put(associationKey(source, app.packageName), ref.link)
        val asset = resolved.asset
        val downloadUrl = mirror?.map(asset.url) ?: asset.url
        return DownloadMeta(
            appId = app.appId, packageName = app.packageName, displayName = app.displayName,
            versionName = resolved.detail.app.versionName, versionCode = resolved.detail.app.versionCode,
            url = downloadUrl, size = resolved.detail.app.apkSize,
            parts = listOf(DownloadPart(asset.name, "base", downloadUrl, resolved.detail.app.apkSize, asset.sha256)),
            icon = app.icon, changeLog = resolved.detail.changeLog, source = source,
        )
    }

    suspend fun checkUpdates(source: AppSource): List<MarketAppInfo> {
        val packages = installed.installed().filter { it.packageName.isNotBlank() && it.versionCode > 0L }
        val tracked = packages.mapNotNull { local -> storedRef(source, local.packageName)?.let { local to it } }
        val results = parallel(tracked) { (local, ref) ->
            val app = resolve(ref, local.packageName, refresh = true, installedVersion = local.versionName)?.detail?.app ?: return@parallel null
            app.takeIf { it.versionCode > local.versionCode }?.copy(
                installedVersionCode = local.versionCode, installedVersionName = local.versionName,
                installedSplits = local.splits, isSystemApp = local.isSystemApp,
            )
        }
        if (results.isNotEmpty() && results.none { it.isSuccess }) results.first().getOrThrow()
        return results.mapNotNull { it.getOrNull() }
    }

    suspend fun checkManualUpdate(source: AppSource, request: ManualUpdateRequest): ManualUpdateResult {
        val ref = storedRef(source, request.packageName) ?: return ManualUpdateResult(ManualUpdateStatus.NOT_FOUND)
        val app = resolve(ref, request.packageName, refresh = true, installedVersion = request.versionName)?.detail?.app
            ?: return ManualUpdateResult(ManualUpdateStatus.NOT_FOUND)
        if (app.versionCode <= request.versionCode) return ManualUpdateResult(ManualUpdateStatus.RECOGNIZED_NO_UPDATE)
        return ManualUpdateResult(ManualUpdateStatus.UPDATE_AVAILABLE, app.copy(
            installedVersionCode = request.versionCode, installedVersionName = request.versionName, installedSplits = request.splits,
        ))
    }

    private suspend fun resolve(
        ref: ReleaseRepositoryRef,
        expectedPackage: String? = null,
        refresh: Boolean = false,
        installedVersion: String = "",
    ): Resolved? {
        val packageName = expectedPackage ?: preferences.read(filterOwnerKey(ref))
        val channel = packageName?.let { ReleaseChannel.fromToken(preferences.read(channelKey(ref.source, it))) }
            ?: ReleaseChannel.SYSTEM
        val includePrereleases = when (channel) {
            ReleaseChannel.SYSTEM -> preferences.read(IncludePrereleaseUpdatesKey) || isPrereleaseVersion(installedVersion)
            ReleaseChannel.STABLE -> false
            ReleaseChannel.PRERELEASE -> true
        }
        val filter = packageName?.let { preferences.read(filterKey(ref, it)) }.orEmpty()
        val exclude = packageName?.let { preferences.read(excludeKey(ref, it)) }.orEmpty()
        val filtered = filter.isNotEmpty() || exclude.isNotEmpty()
        val cacheKey = CacheKey(ref, includePrereleases, packageName, filter, exclude)
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        val cached = mutex.withLock { cache[cacheKey] }
        if (!refresh && cached != null && now - cached.fetchedAt < 5 * 60_000) return cached
        val release = api.latest(ref, includePrereleases) ?: run {
            if (filtered) throw ReleaseAssetFilterException()
            return null
        }
        var firstFailure: Exception? = null
        for (asset in preferredReleaseAssets(release.assets, cpuArchitecture).filter { matchesRules(it.name, filter, exclude) }) {
            val identity = try { inspector.inspect(mirror?.map(asset.url) ?: asset.url, asset.size) }
                catch (error: CancellationException) { throw error }
                catch (error: Exception) { if (firstFailure == null) firstFailure = error; continue }
            if (packageName != null && identity.packageName != packageName) continue
            // 尚未绑定的搜索也要检查识别出的包名，防止绕过该应用已有规则。
            if (packageName == null) {
                val identifiedFilter = preferences.read(filterKey(ref, identity.packageName)).orEmpty()
                val identifiedExclude = preferences.read(excludeKey(ref, identity.packageName)).orEmpty()
                if (!matchesRules(asset.name, identifiedFilter, identifiedExclude)) continue
            }
            val app = MarketAppInfo(
                appId = fdroidStableId(ref.link + "#" + identity.packageName), packageName = identity.packageName,
                displayName = ref.path.substringAfterLast('/'), publisherName = ref.path.substringBeforeLast('/'),
                versionName = identity.versionName, versionCode = identity.versionCode,
                icon = release.icon, apkSize = identity.size.takeIf { it > 0 } ?: asset.size,
                ratingScore = 0.0, changeLog = release.notes, openLink = ref.link, source = ref.source,
            )
            val detail = AppDetail(
                app = app, brief = release.description, introduction = release.description,
                changeLog = release.notes, category = "", ageClassification = "", downloadCount = 0L,
                registrationNum = "", privacyUrl = "", screenshots = emptyList(), comments = emptyList(), sameDeveloperApps = emptyList(),
            )
            val resolved = Resolved(detail, asset, now, cacheKey, release.anonymousGithub)
            mutex.withLock {
                cache[cacheKey] = resolved
                refsById[ref.source to app.appId] = ref
            }
            return resolved
        }
        firstFailure?.let {
            if (filtered) throw MarketException("无法读取符合筛选条件的 Release APK 信息")
            throw MarketException("无法读取 Release APK 信息：${it.message}")
        }
        if (filtered) throw ReleaseAssetFilterException()
        return null
    }

    private suspend fun storedRef(source: AppSource, packageName: String): ReleaseRepositoryRef? =
        preferences.read(associationKey(source, packageName))?.let { parseReleaseRepository(source, it) }

    private fun associationKey(source: AppSource, packageName: String) =
        StringPreferenceKey("release_sources", "${source.token}.$packageName")

    private fun filterKey(ref: ReleaseRepositoryRef, packageName: String) =
        StringPreferenceKey("release_asset_filters", "${ref.source.token}.${ref.path}#$packageName")

    private fun excludeKey(ref: ReleaseRepositoryRef, packageName: String) =
        StringPreferenceKey("release_asset_filters", "${ref.source.token}.${ref.path}#$packageName!exclude")

    private fun channelKey(source: AppSource, packageName: String) =
        StringPreferenceKey("release_channels", "${source.token}.$packageName")

    private fun filterOwnerKey(ref: ReleaseRepositoryRef) =
        StringPreferenceKey("release_asset_filters", "${ref.source.token}.${ref.path}#owner")

    private fun filterOwnersKey(ref: ReleaseRepositoryRef) =
        StringPreferenceKey("release_asset_filters", "${ref.source.token}.${ref.path}#owners")

    private suspend fun <T, R> parallel(items: List<T>, block: suspend (T) -> R): List<Result<R>> = coroutineScope {
        items.chunked(4).flatMap { batch ->
            batch.map { item -> async {
                try { Result.success(block(item)) }
                catch (error: CancellationException) { throw error }
                catch (error: Exception) { Result.failure(error) }
            } }.map { it.await() }
        }
    }
}

private fun matchesReleaseVersion(tag: String, versionName: String): Boolean {
    fun normalize(value: String): String {
        val trimmed = value.trim()
        return if (trimmed.length > 1 && trimmed[0].equals('v', ignoreCase = true) && trimmed[1].isDigit())
            trimmed.drop(1) else trimmed
    }
    val version = normalize(versionName)
    return version.isNotEmpty() && version == normalize(tag)
}

private fun normalizeNativeAbi(value: String): String = when (value.lowercase()) {
    "arm64", "aarch64" -> "arm64-v8a"
    "armv7", "armv7l" -> "armeabi-v7a"
    "amd64" -> "x86_64"
    else -> value.lowercase()
}

internal fun preferredReleaseAssets(assets: List<ReleaseAsset>, cpuArchitecture: String = "arm64-v8a,armeabi-v7a"): List<ReleaseAsset> = assets
    .filterNot { Regex("(?i)(debug|unsigned|unaligned)").containsMatchIn(it.name) }
    .filter { asset ->
        val name = asset.name.lowercase()
        if (name.contains("universal")) true
        else when {
            name.contains("arm64") || name.contains("aarch64") -> cpuArchitecture.contains("arm64") || cpuArchitecture.contains("aarch64")
            name.contains("armeabi") || name.contains("armv7") -> cpuArchitecture.contains("armeabi") || cpuArchitecture.contains("armv7")
            name.contains("x86_64") -> cpuArchitecture.contains("x86_64") || cpuArchitecture.contains("amd64")
            name.contains("x86") -> cpuArchitecture.contains("x86") || cpuArchitecture.contains("amd64")
            else -> true
        }
    }
    .sortedBy { asset ->
        val name = asset.name.lowercase()
        val architectureScore = when {
            name.contains("universal") -> 0
            name.contains("arm64") || name.contains("aarch64") -> 2
            name.contains("armeabi") || name.contains("armv7") -> 3
            name.contains("x86") -> 4
            else -> 1
        }
        architectureScore + if (name.contains("fdroid") || name.contains("f-droid")) 10 else 0
    }
