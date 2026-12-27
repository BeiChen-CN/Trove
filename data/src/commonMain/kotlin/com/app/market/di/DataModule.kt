package com.app.market.di

import com.app.market.data.download.RecordingDownloadRepositoryImpl
import com.app.market.data.local.cache.AppDetailCache
import com.app.market.data.local.cache.AppDetailProfileRepository
import com.app.market.data.local.cache.AppDetailRequestScope
import com.app.market.data.local.cache.PageContentStore
import kotlinx.coroutines.currentCoroutineContext
import com.app.market.data.platform.debugLog
import com.app.market.data.remote.google.GooglePlayWebApi
import com.app.market.data.remote.fdroid.FdroidApi
import com.app.market.data.remote.appchina.AppchinaApi
import com.app.market.data.remote.appchina.AppchinaApiConfig
import com.app.market.data.remote.box7723.Box7723Api
import com.app.market.data.remote.ccplay.CcplayApi
import com.app.market.data.remote.ghzs.GhzsApi
import com.app.market.data.remote.huluxia.HuluxiaApi
import com.app.market.data.remote.lenovo.LenovoApi
import com.app.market.data.remote.nubia.NubiaApi
import com.app.market.data.remote.box7723.Box7723ApiConfig
import com.app.market.data.remote.game4399.Game4399Api
import com.app.market.data.repository.AppchinaRepositoryImpl
import com.app.market.data.repository.Box7723RepositoryImpl
import com.app.market.domain.repository.AppchinaRepository
import com.app.market.domain.repository.Box7723Repository
import com.app.market.data.remote.tencent.TencentApi
import com.app.market.data.remote.tencent.TencentApiConfig
import com.app.market.data.repository.TencentRepositoryImpl
import com.app.market.domain.repository.TencentRepository
import com.app.market.data.remote.coolapk.CoolapkApi
import com.app.market.data.remote.coolapk.CoolapkApiConfig
import com.app.market.data.remote.coolapk.CoolapkSigner
import com.app.market.data.repository.CoolapkRepositoryImpl
import com.app.market.domain.repository.CoolapkRepository
import com.app.market.data.remote.fdroid.FdroidApiConfig
import com.app.market.data.remote.honor.HonorApi
import com.app.market.data.remote.honor.HonorProtocol
import com.app.market.data.remote.huawei.HuaweiApi
import com.app.market.data.remote.huawei.HuaweiProtocol
import com.app.market.data.remote.kuaibao.KuaibaoApi
import com.app.market.data.remote.kuaibao.KuaibaoApiConfig
import com.app.market.data.remote.oppo.OppoApi
import com.app.market.data.remote.samsung.SamsungApi
import com.app.market.data.remote.taptap.TapTapApi
import com.app.market.data.remote.taptap.TapTapApiConfig
import com.app.market.data.remote.vivo.VivoApi
import com.app.market.data.remote.vivo.VivoAuroraApi
import com.app.market.data.remote.vivo.VivoUpdateApi
import com.app.market.data.remote.wandoujia.WandoujiaApi
import com.app.market.data.remote.shoudji.ShoudjiApi
import com.app.market.data.remote.shoudji.ShoudjiApiConfig
import com.app.market.data.remote.x360.X360Api
import com.app.market.data.remote.x360.X360ApiConfig
import com.app.market.data.remote.hais.HaisApi
import com.app.market.data.remote.hais.HaisApiConfig
import com.app.market.data.repository.ShoudjiRepositoryImpl
import com.app.market.data.repository.X360RepositoryImpl
import com.app.market.data.repository.HaisRepositoryImpl
import com.app.market.domain.repository.ShoudjiRepository
import com.app.market.domain.repository.X360Repository
import com.app.market.domain.repository.HaisRepository
import com.app.market.data.remote.wandoujia.WandoujiaApiConfig
import com.app.market.data.remote.xiaomi.UpdateInfoCache
import com.app.market.data.remote.xiaomi.XiaomiApi
import com.app.market.data.remote.xiaomi.XiaomiClient
import com.app.market.data.remote.xiaomi.XiaomiHttpClient
import com.app.market.data.repository.AnonymousAccountRepositoryImpl
import com.app.market.data.repository.AppUpdateRepositoryImpl
import com.app.market.data.repository.FdroidRepositoryImpl
import com.app.market.data.repository.HonorRepositoryImpl
import com.app.market.data.repository.HuaweiRepositoryImpl
import com.app.market.data.repository.KuaibaoRepositoryImpl
import com.app.market.data.repository.MarketRepositoryImpl
import com.app.market.data.repository.MarketLinkResolverImpl
import com.app.market.data.repository.MarketSourceRepositoryImpl
import com.app.market.data.repository.OppoRepositoryImpl
import com.app.market.data.repository.ProfileRepositoryImpl
import com.app.market.data.repository.SamsungRepositoryImpl
import com.app.market.data.repository.TapTapRepositoryImpl
import com.app.market.data.repository.TodayRepositoryImpl
import com.app.market.data.repository.VivoRepositoryImpl
import com.app.market.data.repository.WandoujiaRepositoryImpl
import com.app.market.data.store.AppLanguageRepositoryImpl
import com.app.market.data.store.SearchHistoryRepositoryImpl
import com.app.market.data.store.ThemePreferencesRepositoryImpl
import com.app.market.data.store.UpdateHistoryRepositoryImpl
import com.app.market.data.store.UpdatePreferencesRepositoryImpl
import com.app.market.domain.repository.AccountRepository
import com.app.market.domain.repository.AppLanguageRepository
import com.app.market.domain.repository.AppUpdateRepository
import com.app.market.domain.repository.DownloadRepository
import com.app.market.domain.repository.GooglePlayRepository
import com.app.market.domain.repository.InstalledPackagesRepository
import com.app.market.domain.repository.FdroidRepository
import com.app.market.domain.repository.HonorRepository
import com.app.market.domain.repository.HuaweiRepository
import com.app.market.domain.repository.KuaibaoRepository
import com.app.market.domain.repository.MarketRepository
import com.app.market.domain.repository.MarketLinkResolver
import com.app.market.domain.repository.MarketSourceRepository
import com.app.market.domain.repository.OppoRepository
import com.app.market.domain.repository.ProfileRepository
import com.app.market.domain.repository.SamsungRepository
import com.app.market.domain.repository.TapTapRepository
import com.app.market.domain.repository.SearchHistoryRepository
import com.app.market.domain.repository.ThemePreferencesRepository
import com.app.market.domain.repository.TodayRepository
import com.app.market.domain.repository.UpdateHistoryRepository
import com.app.market.domain.repository.UpdatePreferencesRepository
import com.app.market.domain.repository.VivoRepository
import com.app.market.domain.repository.WandoujiaRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import org.koin.core.module.Module
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import org.koin.dsl.onClose
import org.koin.core.qualifier.named
import com.app.market.data.repository.ReleaseSourceRepository
import com.app.market.data.remote.lsposed.LsposedApi
import com.app.market.data.remote.releases.ReleaseApi
import com.app.market.data.remote.releases.GithubRankingCatalog
import com.app.market.data.remote.releases.GithubDeviceFlow
import com.app.market.data.remote.releases.GithubTokenHolder
import com.app.market.data.store.ReleaseTokenRepositoryImpl
import com.app.market.domain.repository.GithubRepository
import com.app.market.domain.repository.ReleaseTokenRepository
import com.app.market.data.repository.LsposedRepository
import com.app.market.data.remote.fdroid.FdroidNjuMirrorApiConfig
import com.app.market.data.remote.fdroid.FdroidTunaMirrorApiConfig
import com.app.market.data.remote.fdroid.IzzyApiConfig
import com.app.market.data.remote.fdroid.TunaApiConfig
import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.store.FdroidMirrorKey
import com.app.market.domain.model.preference.FdroidMirror
import com.app.market.data.download.MeteredDownloadRepository
import com.app.market.domain.repository.MeteredDownloadConfirmation
import com.app.market.data.store.FeaturePreferencesRepositoryImpl
import com.app.market.data.store.SourceProxyRepositoryImpl
import com.app.market.domain.repository.SourceProxyRepository
import com.app.market.domain.repository.FeaturePreferencesRepository
import com.app.market.domain.repository.DiscoveryRepository
import com.app.market.data.repository.DiscoveryRepositoryImpl
import com.app.market.data.store.SettingsBackupRepositoryImpl
import com.app.market.data.store.SelfUpdatePreferencesRepositoryImpl
import com.app.market.domain.repository.SelfUpdatePreferences
import com.app.market.domain.repository.SettingsBackupRepository
import com.app.market.data.remote.fdroid.CustomFdroidSource
import com.app.market.data.store.FavoritesRepositoryImpl
import com.app.market.data.repository.ReleaseAssociationsRepository
import com.app.market.domain.repository.FavoritesRepository
import com.app.market.domain.repository.ReleaseAssociations
import com.app.market.domain.repository.CustomFdroidRepositories

private val commonDataModule = module {
    singleOf(::FeaturePreferencesRepositoryImpl) { bind<FeaturePreferencesRepository>() }
    singleOf(::SourceProxyRepositoryImpl) { bind<SourceProxyRepository>() }
    singleOf(::DiscoveryRepositoryImpl) { bind<DiscoveryRepository>() }
    single<CoroutineScope> {
        // 数据层后台协程的最后防线：存储/IO 异常记录日志而不是崩溃整个进程
        val handler = CoroutineExceptionHandler { _, error ->
            debugLog("DataScope") { "Uncaught exception in data scope: ${error.stackTraceToString()}" }
        }
        CoroutineScope(SupervisorJob() + Dispatchers.Default + handler)
    }
    single { Json { ignoreUnknownKeys = true; isLenient = true } }

    singleOf(::UpdatePreferencesRepositoryImpl) { bind<UpdatePreferencesRepository>() }
    singleOf(::SettingsBackupRepositoryImpl) { bind<SettingsBackupRepository>() }
    singleOf(::ThemePreferencesRepositoryImpl) { bind<ThemePreferencesRepository>() }
    singleOf(::AppLanguageRepositoryImpl) { bind<AppLanguageRepository>() }
    singleOf(::SearchHistoryRepositoryImpl) { bind<SearchHistoryRepository>() }
    singleOf(::UpdateHistoryRepositoryImpl) { bind<UpdateHistoryRepository>() }

    singleOf(::AnonymousAccountRepositoryImpl) { bind<AccountRepository>() }
    single { com.app.market.data.remote.releases.GithubReleaseMirror(get()) }
    single<AppUpdateRepository> { AppUpdateRepositoryImpl(get(), get(), get()) }
    singleOf(::UpdateInfoCache)
    singleOf(::XiaomiClient)
    singleOf(::XiaomiHttpClient)
    singleOf(::XiaomiApi)
    singleOf(::ProfileRepositoryImpl)
    single<ProfileRepository> { AppDetailProfileRepository(get<ProfileRepositoryImpl>()) }
    singleOf(::MarketRepositoryImpl) { bind<MarketRepository>() }
    single<MarketLinkResolver> { MarketLinkResolverImpl(get()) }
    singleOf(::TodayRepositoryImpl) { bind<TodayRepository>() }
    singleOf(::VivoApi)
    singleOf(::VivoUpdateApi)
    singleOf(::VivoAuroraApi)
    singleOf(::VivoRepositoryImpl) { bind<VivoRepository>() }
    single { WandoujiaApiConfig() }
    singleOf(::WandoujiaApi)
    singleOf(::WandoujiaRepositoryImpl) { bind<WandoujiaRepository>() }
    singleOf(::OppoApi)
    singleOf(::OppoRepositoryImpl) { bind<OppoRepository>() }
    singleOf(::SamsungApi)
    singleOf(::SamsungRepositoryImpl) { bind<SamsungRepository>() }
    singleOf(::HonorProtocol)
    singleOf(::HonorApi)
    singleOf(::HonorRepositoryImpl) { bind<HonorRepository>() }
    singleOf(::HuaweiProtocol)
    singleOf(::HuaweiApi)
    singleOf(::HuaweiRepositoryImpl) { bind<HuaweiRepository>() }
    single { TapTapApiConfig() }
    singleOf(::TapTapApi)
    singleOf(::TapTapRepositoryImpl) { bind<TapTapRepository>() }
    single { KuaibaoApiConfig() }
    singleOf(::KuaibaoApi)
    singleOf(::KuaibaoRepositoryImpl) { bind<KuaibaoRepository>() }
    single { AppchinaApiConfig() }
    singleOf(::AppchinaApi)
    singleOf(::AppchinaRepositoryImpl) { bind<AppchinaRepository>() }
    single { Box7723ApiConfig() }
    singleOf(::Box7723Api)
    singleOf(::Game4399Api)
    singleOf(::Box7723RepositoryImpl) { bind<Box7723Repository>() }
    single { FdroidApiConfig() }
    single { FdroidApi(get(), get(), get()) }
    singleOf(::CustomFdroidSource) { bind<CustomFdroidRepositories>() }
    singleOf(::FavoritesRepositoryImpl) { bind<FavoritesRepository>() }
    singleOf(::SelfUpdatePreferencesRepositoryImpl) { bind<SelfUpdatePreferences>() }
    single<ReleaseAssociations> {
        ReleaseAssociationsRepository(
            get(),
            get<com.app.market.data.remote.xiaomi.platform.DeviceDefaultsDataSource>().current().cpuArchitecture,
            get(),
            get(),
        )
    }
    single<FdroidRepository> {
        val preferences = get<PreferencesDataSource>()
        val official = get<FdroidApi>()
        val tuna = get<FdroidApi>(named("fdroid-mirror-tuna"))
        val nju = get<FdroidApi>(named("fdroid-mirror-nju"))
        FdroidRepositoryImpl(get()) {
            // 每次操作从已提交的设置中取值，避免初始化或设置观察的延迟。
            val mirror = currentCoroutineContext()[AppDetailRequestScope]?.mirror
                ?: FdroidMirror.fromToken(preferences.read(FdroidMirrorKey))
            when (mirror) {
                FdroidMirror.OFFICIAL -> official
                FdroidMirror.TUNA -> tuna
                FdroidMirror.NJU -> nju
            }
        }
    }
    single(named("fdroid-mirror-tuna")) { FdroidApi(get(), FdroidTunaMirrorApiConfig, get(named("tuna")), get(named("tuna-archive"))) }
    single(named("fdroid-mirror-nju")) { FdroidApi(get(), FdroidNjuMirrorApiConfig, get(named("nju")), get(named("nju-archive"))) }
    single(named("izzy")) { FdroidApi(get(), IzzyApiConfig, get(named("izzy"))) }
    single<FdroidRepository>(named("izzy")) { FdroidRepositoryImpl(api = get(named("izzy")), installedPackages = get()) }
    single(named("tuna")) { FdroidApi(get(), TunaApiConfig, get(named("tuna"))) }
    single<FdroidRepository>(named("tuna")) { FdroidRepositoryImpl(api = get(named("tuna")), installedPackages = get()) }
    single { GithubTokenHolder() }
    single { ReleaseApi(get(), get()) }
    single { GithubRankingCatalog(get(), get()) } onClose { it?.close() }
    single { com.app.market.data.remote.translation.TranslationRepositoryImpl(get(), get()) } onClose { it?.close() }
    single<com.app.market.domain.repository.TranslationRepository> { get<com.app.market.data.remote.translation.TranslationRepositoryImpl>() }
    singleOf(::ReleaseTokenRepositoryImpl) { bind<ReleaseTokenRepository>() }
    singleOf(::GithubDeviceFlow)
    single {
        ReleaseSourceRepository(
            get(), get(), get(), get(),
            get<com.app.market.data.remote.xiaomi.platform.DeviceDefaultsDataSource>().current().cpuArchitecture,
            get(), pageContentStore = get<PageContentStore>(),
        )
    }
    single<GithubRepository> { get<ReleaseSourceRepository>() }
    singleOf(::LsposedApi)
    single { LsposedRepository(get(), get(), get(), get<com.app.market.data.remote.xiaomi.platform.DeviceDefaultsDataSource>().current().cpuArchitecture, get()) }
    single { TencentApiConfig() }
    singleOf(::TencentApi)
    singleOf(::TencentRepositoryImpl) { bind<TencentRepository>() }
    single { CoolapkApiConfig() }
    single { CoolapkSigner() }
    single { CoolapkApi(get(), get(), get()) } onClose { it?.close() }
    singleOf(::CoolapkRepositoryImpl) { bind<CoolapkRepository>() }
    single { X360ApiConfig() }
    singleOf(::X360Api)
    singleOf(::X360RepositoryImpl) { bind<X360Repository>() }
    single { ShoudjiApiConfig() }
    singleOf(::ShoudjiApi)
    singleOf(::ShoudjiRepositoryImpl) { bind<ShoudjiRepository>() }
    singleOf(::GooglePlayWebApi)
    single { com.app.market.data.remote.aptoide.AptoideApi(get()) }
    single { com.app.market.data.remote.apkpure.ApkPureApi(get()) }
    singleOf(::HuluxiaApi)
    singleOf(::CcplayApi)
    singleOf(::GhzsApi)
    singleOf(::LenovoApi)
    singleOf(::NubiaApi)
    single { com.app.market.data.remote.google.GooglePlayHistory(get()) } onClose { it?.close() }
    single<GooglePlayRepository> { createGooglePlayRepository(get(), get(), get()) { get() } } onClose { it?.close() }
    single { HaisApiConfig() }
    singleOf(::HaisApi)
    singleOf(::HaisRepositoryImpl) { bind<HaisRepository>() }
    single<AppDetailCache> {
        val preferences = get<PreferencesDataSource>()
        AppDetailCache(
            store = get<PageContentStore>(), profiles = get<ProfileRepositoryImpl>(),
            fdroidMirror = { FdroidMirror.fromToken(preferences.read(FdroidMirrorKey)) },
            isXiaomiAnonymous = get<AccountRepository>() is AnonymousAccountRepositoryImpl,
        )
    }
    single<MarketSourceRepository> {
        MarketSourceRepositoryImpl(
            market = get(), today = get(), vivo = get(), wandoujia = get(), oppo = get(),
            samsung = get(), honor = get(), huawei = get(), tapTap = get(), kuaibao = get(), appchina = get(), box7723 = get(),
            fdroid = get(), coolapk = get(), tencent = get(), izzy = get(named("izzy")), releases = get(),
            lsposed = get(), tuna = get(named("tuna")),
            x360 = get(), shoudji = get(), hais = get(), google = get(), googleDelivery = get(), detailCache = get(),
            githubCatalog = get(), googleHistory = get(), aptoide = get(), apkPure = get(),
            customFdroid = get(), game4399 = get(), huluxia = get(), ccplay = get(), ghzs = get(),
            lenovo = get(), nubia = get(),
        )
    }

    singleOf(::RecordingDownloadRepositoryImpl)
    single { MeteredDownloadRepository(get<RecordingDownloadRepositoryImpl>(), get(), get()) }
    single<DownloadRepository> { get<MeteredDownloadRepository>() }
    single<MeteredDownloadConfirmation> { get<MeteredDownloadRepository>() }
}

internal expect fun createGooglePlayRepository(
    web: GooglePlayWebApi,
    installedPackages: InstalledPackagesRepository,
    http: io.ktor.client.HttpClient,
    snapshot: () -> com.app.market.domain.model.download.GooglePlayDeviceSnapshot,
): GooglePlayRepository

internal expect val platformDataModule: Module

/** Complete data graph loaded by an application composition root. */
val dataModules: List<Module>
    get() = listOf(commonDataModule, platformDataModule)
