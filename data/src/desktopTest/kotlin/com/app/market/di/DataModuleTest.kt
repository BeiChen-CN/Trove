package com.app.market.di

import com.app.market.domain.repository.AccountRepository
import com.app.market.domain.repository.AppchinaRepository
import com.app.market.domain.repository.TencentRepository
import com.app.market.domain.repository.CoolapkRepository
import com.app.market.domain.repository.DownloadRepository
import com.app.market.domain.repository.InstalledApkHashRepository
import com.app.market.domain.repository.InstalledPackagesRepository
import com.app.market.domain.repository.InstallerDiscoveryRepository
import com.app.market.domain.repository.InstallerPreferencesRepository
import com.app.market.domain.repository.MarketRepository
import com.app.market.domain.repository.MarketSourceRepository
import com.app.market.domain.repository.OppoRepository
import com.app.market.domain.repository.PackageRepository
import com.app.market.domain.repository.ProfileRepository
import com.app.market.domain.repository.SavedPackageRepository
import com.app.market.domain.repository.SearchHistoryRepository
import com.app.market.domain.repository.ThemePreferencesRepository
import com.app.market.domain.repository.TodayRepository
import com.app.market.domain.repository.UpdateHistoryRepository
import com.app.market.domain.repository.UpdatePreferencesRepository
import com.app.market.domain.repository.VivoRepository
import com.app.market.domain.repository.WandoujiaRepository
import org.koin.core.KoinApplication
import org.koin.dsl.module
import com.app.market.domain.model.download.GooglePlayDeviceSnapshot
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.repository.GooglePlayRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.Test
import kotlin.test.assertNotNull

class DataModuleTest {
    @Test
    fun snapshotFailureIsIsolatedToGoogleRequestsAndRetried() = runTest {
        var attempts = 0
        val failure = IllegalStateException("device snapshot failed")
        val application = KoinApplication.init().modules(dataModules + module {
            single<GooglePlayDeviceSnapshot> { attempts++; throw failure }
        })
        try {
            val source = application.koin.get<MarketSourceRepository>()
            assertNotNull(application.koin.get<VivoRepository>())
            val google = application.koin.get<GooglePlayRepository>()
            assertEquals(0, attempts)
            assertTrue(source.categoryOptions(AppSource.VIVO, com.app.market.domain.model.market.AppCategory.APPS).isEmpty())
            assertEquals(0, attempts)

            fun hasSnapshotFailure(error: Throwable): Boolean =
                generateSequence(error) { it.cause }.any { it === failure }

            assertTrue(hasSnapshotFailure(assertFailsWith<Exception> { google.queryVersion("com.example.app") }))
            assertEquals(1, attempts)
            val app = MarketAppInfo(1, "com.example.app", "Example", "", "", 0, "", 0, ratingScore = 0.0, source = AppSource.GOOGLE)
            assertTrue(hasSnapshotFailure(assertFailsWith<Exception> { source.downloadMeta(AppSource.GOOGLE, app) }))
            assertEquals(2, attempts)
        } finally {
            application.close()
        }
    }

    @Test
    fun resolvesEveryDomainRepositoryBinding() {
        val application = KoinApplication.init().modules(dataModules)
        try {
            with(application.koin) {
                assertNotNull(get<AccountRepository>())
                assertNotNull(get<AppchinaRepository>())
                assertNotNull(get<DownloadRepository>())
                assertNotNull(get<InstalledApkHashRepository>())
                assertNotNull(get<InstalledPackagesRepository>())
                assertNotNull(get<InstallerPreferencesRepository>())
                assertNotNull(get<InstallerDiscoveryRepository>())
                assertNotNull(get<MarketRepository>())
                assertNotNull(get<MarketSourceRepository>())
                assertNotNull(get<CoolapkRepository>())
                assertNotNull(get<TencentRepository>())
                assertNotNull(get<PackageRepository>())
                assertNotNull(get<ProfileRepository>())
                assertNotNull(get<SavedPackageRepository>())
                assertNotNull(get<SearchHistoryRepository>())
                assertNotNull(get<TodayRepository>())
                assertNotNull(get<ThemePreferencesRepository>())
                assertNotNull(get<UpdateHistoryRepository>())
                assertNotNull(get<UpdatePreferencesRepository>())
                assertNotNull(get<VivoRepository>())
                assertNotNull(get<WandoujiaRepository>())
                assertNotNull(get<OppoRepository>())
            }
        } finally {
            application.close()
        }
    }
}
