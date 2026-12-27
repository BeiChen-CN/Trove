package com.app.market.di

import android.content.Context
import com.app.market.data.local.BackupPreferencesDataSource
import com.app.market.data.remote.fdroid.CustomFdroidApiFactory
import com.app.market.data.remote.fdroid.JvmCustomFdroidApiFactory
import com.app.market.data.download.PlatformDownloadDataSource
import com.app.market.data.remote.fdroid.FdroidIndexCache
import com.app.market.data.remote.fdroid.JvmFdroidIndexCache
import com.app.market.data.install.AndroidInstallRepositoryImpl
import com.app.market.data.install.DeltaFallbackBus
import com.app.market.data.install.PackageStagingDownloader
import com.app.market.data.install.RemotePackageDownloader
import com.app.market.data.install.ThirdPartyInstallEngine
import com.app.market.data.install.backend.DhizukuInstallerBackend
import com.app.market.data.install.backend.InstallerBackendSelector
import com.app.market.data.install.backend.PrivilegedPackageInstallerFactory
import com.app.market.data.install.backend.RootInstallerBackend
import com.app.market.data.install.backend.ShizukuInstallerBackend
import com.app.market.data.install.backend.StandardInstallerBackend
import com.app.market.data.install.backend.root.RootBinderBridge
import com.app.market.data.install.network.ArtifactSourceReader
import com.app.market.data.install.network.InstallHttpClient
import com.app.market.data.install.network.SystemPackageDownloader
import com.app.market.data.install.platform.InstallResultHandler
import com.app.market.data.install.platform.InstallTaskProcessor
import com.app.market.data.install.platform.PackageChangeHandler
import com.app.market.data.install.platform.SavedPackageInstallLauncher
import com.app.market.data.install.storage.ArtifactStagingStore
import com.app.market.data.install.storage.MediaStorePackageStore
import com.app.market.data.install.storage.SavedPackageIndex
import com.app.market.data.install.task.InstallTaskStore
import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.local.PreferencesDataSourceImpl
import com.app.market.data.local.cache.JvmPageContentStore
import com.app.market.data.local.cache.PageContentStore
import com.app.market.data.platform.AndroidThemePlatformPreferences
import com.app.market.data.platform.ThemePlatformPreferences
import com.app.market.data.platform.createAndroidHttpClient
import com.app.market.data.remote.xiaomi.platform.AndroidDeviceDefaultsDataSource
import com.app.market.data.remote.xiaomi.platform.AndroidInstalledApkHashRepositoryImpl
import com.app.market.data.remote.xiaomi.platform.AndroidInstalledPackagesRepositoryImpl
import com.app.market.data.remote.xiaomi.platform.AndroidXiaomiDeviceIdentityDataSource
import com.app.market.data.remote.xiaomi.platform.DeviceDefaultsDataSource
import com.app.market.data.remote.xiaomi.platform.XiaomiDeviceIdentityDataSource
import com.app.market.data.repository.AndroidDownloadDataSource
import com.app.market.data.repository.AndroidInstallerDiscoveryRepositoryImpl
import com.app.market.data.repository.InstallerPreferencesRepositoryImpl
import com.app.market.data.repository.AndroidInstalledRepoHintsRepository
import com.app.market.data.repository.DiagnosticLogRepositoryImpl
import com.app.market.domain.repository.DiagnosticLogRepository
import com.app.market.domain.repository.InstalledRepoHintsRepository
import com.app.market.data.repository.PackageRepositoryImpl
import com.app.market.data.repository.SavedPackageRepositoryImpl
import com.app.market.domain.repository.InstallRepository
import com.app.market.domain.repository.InstalledApkHashRepository
import com.app.market.domain.repository.InstalledPackagesRepository
import com.app.market.domain.repository.InstallerDiscoveryRepository
import com.app.market.domain.repository.InstallerPreferencesRepository
import com.app.market.domain.repository.PackageRepository
import com.app.market.domain.repository.SavedPackageRepository
import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import org.koin.core.qualifier.named
import com.app.market.data.remote.fdroid.FdroidNjuMirrorApiConfig
import com.app.market.data.remote.fdroid.IzzyApiConfig
import com.app.market.data.remote.fdroid.TunaApiConfig
import com.app.market.data.download.AndroidNetworkMetering
import com.app.market.data.download.NetworkMetering
import com.app.market.data.remote.releases.JvmReleaseApkInspector
import com.app.market.data.remote.releases.ReleaseApkInspector
import java.io.File

internal actual val platformDataModule: Module = module {
    single { com.app.market.data.remote.google.googlePlaySnapshot(com.aurora.gplayapi.android.NativeDeviceProperties.read(get<Context>())) }
    singleOf(::AndroidNetworkMetering) { bind<NetworkMetering>() }
    single<FdroidIndexCache>(named("tuna")) { JvmFdroidIndexCache(File(get<Context>().cacheDir, "fdroid-tuna"), get(), TunaApiConfig) }
    single<FdroidIndexCache>(named("nju")) { JvmFdroidIndexCache(File(get<Context>().cacheDir, "fdroid-nju"), get(), FdroidNjuMirrorApiConfig) }
    single<FdroidIndexCache>(named("tuna-archive")) {
        JvmFdroidIndexCache(File(get<Context>().cacheDir, "fdroid-tuna-archive"), get(), TunaApiConfig, archive = true)
    }
    single<FdroidIndexCache>(named("nju-archive")) {
        JvmFdroidIndexCache(File(get<Context>().cacheDir, "fdroid-nju-archive"), get(), FdroidNjuMirrorApiConfig, archive = true)
    }
    single<ReleaseApkInspector> { JvmReleaseApkInspector(get()) }
    single<FdroidIndexCache>(named("izzy")) { JvmFdroidIndexCache(File(get<Context>().cacheDir, "izzyondroid"), get(), IzzyApiConfig) }
    single { createAndroidHttpClient(get()) }
    single<DiagnosticLogRepository>(createdAtStart = true) {
        val context = get<Context>()
        DiagnosticLogRepositoryImpl(get()) { File(context.noBackupFilesDir, "diagnostics") }
    }
    single<CustomFdroidApiFactory> { JvmCustomFdroidApiFactory(get(), File(get<Context>().cacheDir, "fdroid-custom")) }
    single<FdroidIndexCache> { JvmFdroidIndexCache(File(get<Context>().cacheDir, "fdroid"), get(), get()) }
    singleOf(::PreferencesDataSourceImpl) {
        bind<PreferencesDataSource>()
        bind<BackupPreferencesDataSource>()
    }
    single<PageContentStore> { JvmPageContentStore(File(get<Context>().cacheDir, "page-content")) }
    singleOf(::AndroidThemePlatformPreferences) { bind<ThemePlatformPreferences>() }
    singleOf(::AndroidDeviceDefaultsDataSource) { bind<DeviceDefaultsDataSource>() }
    singleOf(::AndroidXiaomiDeviceIdentityDataSource) { bind<XiaomiDeviceIdentityDataSource>() }
    singleOf(::AndroidInstalledPackagesRepositoryImpl) { bind<InstalledPackagesRepository>() }
    singleOf(::AndroidInstalledRepoHintsRepository) { bind<InstalledRepoHintsRepository>() }
    singleOf(::AndroidInstalledApkHashRepositoryImpl) { bind<InstalledApkHashRepository>() }
    singleOf(::PackageRepositoryImpl) {
        bind<PackageRepository>()
        bind<PackageChangeHandler>()
    }
    singleOf(::InstallerPreferencesRepositoryImpl) { bind<InstallerPreferencesRepository>() }
    singleOf(::AndroidInstallerDiscoveryRepositoryImpl) { bind<InstallerDiscoveryRepository>() }

    singleOf(::InstallTaskStore)
    singleOf(::SavedPackageIndex)
    singleOf(::MediaStorePackageStore)
    singleOf(::ArtifactStagingStore)
    singleOf(::InstallHttpClient)
    singleOf(::SystemPackageDownloader)
    singleOf(::DeltaFallbackBus)
    singleOf(::ArtifactSourceReader)
    singleOf(::PackageStagingDownloader)
    singleOf(::PrivilegedPackageInstallerFactory)
    singleOf(::RootBinderBridge)
    singleOf(::StandardInstallerBackend)
    singleOf(::RootInstallerBackend)
    singleOf(::ShizukuInstallerBackend)
    singleOf(::DhizukuInstallerBackend)
    singleOf(::InstallerBackendSelector)
    singleOf(::ThirdPartyInstallEngine)
    singleOf(::AndroidInstallRepositoryImpl) { bind<InstallRepository>() }
    singleOf(::RemotePackageDownloader)
    singleOf(::SavedPackageRepositoryImpl) { bind<SavedPackageRepository>() }
    singleOf(::AndroidDownloadDataSource) {
        bind<PlatformDownloadDataSource>()
        bind<InstallTaskProcessor>()
        bind<InstallResultHandler>()
        bind<SavedPackageInstallLauncher>()
    }
}
