package com.app.market.di

import com.app.market.data.platform.sourceProxyRepository
import com.app.market.data.remote.google.GooglePlayBrowsing
import com.app.market.data.remote.google.GooglePlayDelivery
import com.app.market.data.remote.google.GooglePlayDeliveryClient
import com.app.market.data.remote.google.GooglePlayRelease
import com.app.market.data.remote.google.GooglePlayVersion
import com.app.market.data.remote.google.GooglePlayWebApi
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.HistoricalVersion
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateResult
import com.app.market.domain.model.update.ManualUpdateStatus
import com.app.market.domain.repository.GooglePlayAppVersion
import com.app.market.domain.repository.GooglePlayRepository
import com.app.market.domain.repository.InstalledPackagesRepository
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive

internal actual fun createGooglePlayRepository(
    web: GooglePlayWebApi,
    installedPackages: InstalledPackagesRepository,
    http: io.ktor.client.HttpClient,
    snapshot: () -> com.app.market.domain.model.download.GooglePlayDeviceSnapshot,
): GooglePlayRepository = GooglePlayRepositoryAdapter(
    lazyGooglePlayDelivery(snapshot) { GooglePlayDeliveryClient(it, http.sourceProxyRepository) },
    installedPackages,
    GooglePlayBrowsing(http),
) { web.detail(it).app }

internal fun lazyGooglePlayDelivery(
    snapshot: () -> com.app.market.domain.model.download.GooglePlayDeviceSnapshot,
    create: (com.app.market.domain.model.download.GooglePlayDeviceSnapshot) -> GooglePlayDelivery,
): GooglePlayDelivery = object : GooglePlayDelivery {
    // 初始化失败时 lazy 会在下一次请求重试，成功后共享同一设备画像和客户端。
    private val delivery: GooglePlayDelivery by lazy { create(snapshot()) }

    override suspend fun queryVersion(packageName: String) = delivery.queryVersion(packageName)
    override suspend fun resolve(packageName: String) = delivery.resolve(packageName)
    override suspend fun resolveVersion(packageName: String, versionCode: Long) =
        delivery.resolveVersion(packageName, versionCode)
}

internal const val UPDATE_CHECK_CONCURRENCY = 6

internal class GooglePlayRepositoryAdapter(
    private val delivery: GooglePlayDelivery,
    private val installedPackages: InstalledPackagesRepository,
    private val browsing: GooglePlayBrowsing? = null,
    private val detail: suspend (String) -> MarketAppInfo,
) : GooglePlayRepository {
    override suspend fun categoryOptions(category: com.app.market.domain.model.market.AppCategory) =
        requireNotNull(browsing).options(category)

    override suspend fun browseCategory(category: com.app.market.domain.model.market.AppCategory, optionId: String?, page: Int) =
        requireNotNull(browsing).browse(category, optionId, page)

    override fun close() { browsing?.close() }

    private suspend fun validatedVersion(packageName: String): GooglePlayVersion {
        val version = delivery.queryVersion(packageName)
        if (version.packageName != packageName || version.versionCode <= 0) {
            throw MarketException("Invalid Google Play version response")
        }
        return version
    }

    override suspend fun queryVersion(packageName: String): GooglePlayAppVersion {
        val version = validatedVersion(packageName)
        return GooglePlayAppVersion(version.packageName, version.versionCode, version.versionName)
    }

    override suspend fun downloadMeta(app: MarketAppInfo): DownloadMeta {
        val release = if (app.versionCode > 0) delivery.resolveVersion(app.packageName, app.versionCode)
            else delivery.resolve(app.packageName)
        if (app.versionCode > 0 && release.versionCode != app.versionCode) {
            throw MarketException("Google Play version changed; refresh the app before downloading")
        }
        return downloadMeta(app, release)
    }

    override suspend fun historicalDownloadMeta(version: HistoricalVersion): DownloadMeta {
        val release = delivery.resolveVersion(version.packageName, version.versionCode)
        if (release.versionCode != version.versionCode) {
            throw MarketException("Google Play no longer offers the requested version")
        }
        val app = MarketAppInfo(
            appId = version.appId, packageName = version.packageName, displayName = version.displayName,
            publisherName = "", versionName = version.versionName, versionCode = version.versionCode,
            icon = version.icon, apkSize = version.size, ratingScore = 0.0, source = AppSource.GOOGLE,
        )
        return downloadMeta(app, release)
    }

    private fun downloadMeta(app: MarketAppInfo, release: GooglePlayRelease): DownloadMeta {
        requireRelease(release, app.packageName)
        val parts = release.files.sortedBy { if (it.splitId == "base") 0 else 1 }.map { file ->
            if (file.splitId != "base" && !file.splitId.startsWith("split:")) {
                throw MarketException("Google Play file type is not supported")
            }
            val size = file.size?.takeIf { it > 0 } ?: throw MarketException("Google Play file size is missing")
            val hash = file.sha256 ?: file.sha1 ?: file.md5 ?: throw MarketException("Google Play file checksum is missing")
            DownloadPart(
                name = if (file.splitId == "base") "base" else file.splitId.removePrefix("split:"),
                type = if (file.splitId == "base") "base" else "split",
                url = "", size = size, hash = hash,
                googleSplitId = if (file.splitId == "base") "" else file.splitId,
            )
        }
        return DownloadMeta(
            appId = app.appId, packageName = app.packageName, displayName = app.displayName,
            versionName = app.versionName.takeIf { app.versionCode == release.versionCode }.orEmpty(),
            versionCode = release.versionCode, url = "",
            size = parts.sumOf { it.size }, parts = parts, installedBaseApkPath = app.installedBaseApkPath,
            icon = app.icon, changeLog = app.changeLog, source = AppSource.GOOGLE,
            googleOfferType = release.offerType, googleDeviceSnapshot = release.deviceSnapshot,
        )
    }

    override suspend fun checkManualUpdate(request: ManualUpdateRequest): ManualUpdateResult {
        val version = validatedVersion(request.packageName)
        if (!version.availableForUpdate || version.versionCode <= request.versionCode) {
            return ManualUpdateResult(ManualUpdateStatus.RECOGNIZED_NO_UPDATE)
        }
        val app = detail(request.packageName)
        if (app.packageName != request.packageName) throw MarketException("Google Play detail identity mismatch")
        return ManualUpdateResult(ManualUpdateStatus.UPDATE_AVAILABLE, app.copy(
            versionName = version.versionName, versionCode = version.versionCode, installedVersionCode = request.versionCode,
            installedVersionName = request.versionName, installedOldApkHash = request.oldApkHash,
            installedSplits = request.splits, isSystemApp = request.isSystemApp,
        ))
    }

    override suspend fun checkUpdates(): List<MarketAppInfo> = coroutineScope {
        val installed = installedPackages.installed().filter { it.packageName.isNotBlank() && it.versionCode > 0 }
        val results = arrayOfNulls<ManualUpdateResult>(installed.size)
        val errors = arrayOfNulls<Exception>(installed.size)
        val next = AtomicInteger(0)
        List(minOf(UPDATE_CHECK_CONCURRENCY, installed.size)) {
            async {
                while (true) {
                    ensureActive()
                    val index = next.getAndIncrement()
                    if (index >= installed.size) break
                    val local = installed[index]
                    try {
                        val result = checkManualUpdate(ManualUpdateRequest(
                            packageName = local.packageName, versionCode = local.versionCode,
                            versionName = local.versionName, isSystemApp = local.isSystemApp,
                            oldApkHash = local.oldApkHash, splits = local.splits,
                            apkSource = local.apkSource, installedBy = local.installedBy,
                        ))
                        ensureActive()
                        results[index] = result.copy(app = result.app?.copy(installedBaseApkPath = local.baseApkPath))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        ensureActive()
                        errors[index] = error
                    }
                }
            }
        }.awaitAll()
        if (installed.isNotEmpty() && results.all { it == null }) throw requireNotNull(errors.firstOrNull { it != null })
        results.mapNotNull { it?.app }
    }

    private fun requireRelease(release: GooglePlayRelease, packageName: String) {
        if (release.packageName != packageName || release.versionCode <= 0 || release.offerType <= 0 ||
            release.files.count { it.splitId == "base" } != 1 ||
            release.files.map { it.splitId }.toSet().size != release.files.size
        ) throw MarketException("Invalid Google Play delivery response")
    }
}
