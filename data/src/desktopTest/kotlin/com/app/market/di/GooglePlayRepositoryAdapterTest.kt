package com.app.market.di

import com.app.market.data.remote.google.GooglePlayDelivery
import com.app.market.data.remote.google.GooglePlayFile
import com.app.market.data.remote.google.GooglePlayRelease
import com.app.market.data.remote.google.GooglePlayVersion
import com.app.market.data.remote.google.toGooglePlayVersion
import com.app.market.domain.model.installed.InstalledPackage
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.HistoricalVersion
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateStatus
import com.app.market.domain.repository.InstalledPackagesRepository
import com.aurora.gplayapi.model.App
import com.aurora.gplayapi.model.Restriction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GooglePlayRepositoryAdapterTest {
    @Test fun lazyDeliveryRetriesInitializationAndReusesSnapshot() = runTest {
        var snapshots = 0
        var creations = 0
        val failure = IllegalStateException("profile parse failed")
        val usedSnapshots = mutableListOf<com.app.market.domain.model.download.GooglePlayDeviceSnapshot>()
        val lazyDelivery = lazyGooglePlayDelivery(
            snapshot = { snapshots++; snapshot },
            create = { device ->
                creations++
                if (creations == 1) throw failure
                usedSnapshots.add(device)
                object : GooglePlayDelivery {
                    override suspend fun queryVersion(packageName: String) = GooglePlayVersion(packageName, 12)
                    override suspend fun resolve(packageName: String) = release.copy(deviceSnapshot = device)
                }
            },
        )
        val repository = GooglePlayRepositoryAdapter(lazyDelivery, InstalledPackagesRepository { emptyList() }) { app }
        assertEquals(0, snapshots)
        assertTrue(assertFailsWith<IllegalStateException> { repository.queryVersion(app.packageName) } === failure)
        assertEquals(1, snapshots)
        assertEquals(12L, repository.queryVersion(app.packageName).versionCode)
        assertEquals(snapshot, repository.downloadMeta(app).googleDeviceSnapshot)
        assertEquals(listOf(snapshot), usedSnapshots)
        assertEquals(2, snapshots)
        assertEquals(2, creations)
    }

    private val app = MarketAppInfo(1, "com.example.app", "Example", "", "", 0, "", 0, ratingScore = 0.0,
        source = AppSource.GOOGLE, downloadBlockReason = "pending integration")
    private val snapshot = com.app.market.data.remote.google.desktopGooglePlaySnapshot()
    private val release = GooglePlayRelease(app.packageName, 12, 1, listOf(
        GooglePlayFile("split:config.en", 20, null, "a".repeat(40), null),
        GooglePlayFile("base", 100, "b".repeat(64), null, null),
    ), snapshot)
    private fun adapter(current: GooglePlayRelease = release) = GooglePlayRepositoryAdapter(
        object : GooglePlayDelivery {
            override suspend fun queryVersion(packageName: String) = GooglePlayVersion(current.packageName, current.versionCode, "12.0")
            override suspend fun resolve(packageName: String) = current
        },
        InstalledPackagesRepository { listOf(InstalledPackage(app.packageName, 10, false, baseApkPath = "/base.apk")) },
    ) { app }

    @Test fun mapsVerifiedIdentityWithoutCredentials() = runTest {
        val meta = adapter().downloadMeta(app)
        assertEquals(12L, meta.versionCode)
        assertEquals(1, meta.googleOfferType)
        assertEquals(snapshot, meta.googleDeviceSnapshot)
        assertEquals(listOf("", "split:config.en"), meta.parts.map { it.googleSplitId })
        assertEquals(listOf("b".repeat(64), "a".repeat(40)), meta.parts.map { it.hash })
        assertTrue(meta.parts.all { it.url.isEmpty() })
        assertEquals(120L, meta.size)
        assertEquals("", adapter().downloadMeta(app.copy(versionName = "stale")).versionName)
        assertEquals("12.0", adapter().downloadMeta(app.copy(versionCode = 12, versionName = "12.0")).versionName)
    }

    @Test fun checksInstalledVersionAndPreservesDownloadBlock() = runTest {
        val repository = adapter()
        assertEquals(ManualUpdateStatus.RECOGNIZED_NO_UPDATE,
            repository.checkManualUpdate(ManualUpdateRequest(app.packageName, 12)).status)
        val update = repository.checkUpdates().single()
        assertEquals(12L, update.versionCode)
        assertEquals("12.0", update.versionName)
        assertEquals(10L, update.installedVersionCode)
        assertEquals("/base.apk", update.installedBaseApkPath)
        assertEquals("pending integration", update.downloadBlockReason)
    }

    @Test fun versionChecksDoNotResolveDeliveryAndValidateIdentity() = runTest {
        var resolves = 0
        var returnedPackage = app.packageName
        var returnedVersion = 12L
        var detailApp = app
        val repository = GooglePlayRepositoryAdapter(
            object : GooglePlayDelivery {
                override suspend fun queryVersion(packageName: String) = GooglePlayVersion(returnedPackage, returnedVersion)
                override suspend fun resolve(packageName: String): GooglePlayRelease {
                    resolves++
                    error("delivery unavailable")
                }
            },
            InstalledPackagesRepository { emptyList() },
        ) { detailApp }
        val version = repository.queryVersion(app.packageName)
        assertEquals(app.packageName, version.packageName)
        assertEquals(12L, version.versionCode)
        assertEquals(ManualUpdateStatus.UPDATE_AVAILABLE, repository.checkManualUpdate(ManualUpdateRequest(app.packageName, 10)).status)
        assertEquals(0, resolves)
        returnedPackage = "com.other.app"
        assertFailsWith<Exception> { repository.queryVersion(app.packageName) }
        assertFailsWith<Exception> { repository.checkManualUpdate(ManualUpdateRequest(app.packageName, 10)) }
        returnedPackage = app.packageName
        returnedVersion = 0
        assertFailsWith<Exception> { repository.checkManualUpdate(ManualUpdateRequest(app.packageName, 10)) }
        returnedVersion = 12
        detailApp = app.copy(packageName = "com.other.app")
        assertFailsWith<Exception> { repository.checkManualUpdate(ManualUpdateRequest(app.packageName, 10)) }
        assertEquals(0, resolves)
    }

    @Test fun anonymousUpdateChecksSkipPaidAndRestrictedOffersButKeepVersionInformation() = runTest {
        val offer = App(packageName = app.packageName, versionCode = 12, versionName = "12.0")
        var current = offer
        val repository = GooglePlayRepositoryAdapter(
            object : GooglePlayDelivery {
                override suspend fun queryVersion(packageName: String) = current.toGooglePlayVersion()
                override suspend fun resolve(packageName: String) = error("unexpected delivery")
            },
            InstalledPackagesRepository { listOf(InstalledPackage(app.packageName, 10, false)) },
        ) { app }
        val request = ManualUpdateRequest(app.packageName, 10)
        for (blocked in listOf(
            offer.copy(price = "USD 3.99"),
            offer.copy(restriction = Restriction.UNAVAILABLE_UNLESS_PURCHASED),
            offer.copy(isFree = true, restriction = Restriction.UNAVAILABLE_DEVICE_HARDWARE),
            offer.copy(isFree = true, restriction = Restriction.UNAVAILABLE_COUNTRY),
        )) {
            current = blocked
            assertEquals(12L, repository.queryVersion(app.packageName).versionCode)
            assertEquals(ManualUpdateStatus.RECOGNIZED_NO_UPDATE, repository.checkManualUpdate(request).status)
            assertTrue(repository.checkUpdates().isEmpty())
        }
        for (available in listOf(offer, offer.copy(isFree = true, price = "Free"))) {
            current = available
            assertEquals(12L, repository.checkUpdates().single().versionCode)
        }
    }

    @Test fun preservesLongVersionCodesAndUsesMatchingVersionName() = runTest {
        val code = 4_294_967_297L
        val repository = GooglePlayRepositoryAdapter(
            object : GooglePlayDelivery {
                override suspend fun queryVersion(packageName: String) = GooglePlayVersion(packageName, code, "new")
                override suspend fun resolve(packageName: String): GooglePlayRelease = error("unexpected delivery")
            },
            InstalledPackagesRepository { emptyList() },
        ) { app.copy(versionName = "old", versionCode = 1) }
        val update = repository.checkManualUpdate(ManualUpdateRequest(app.packageName, code - 1)).app!!
        assertEquals(code, update.versionCode)
        assertEquals("new", update.versionName)
        assertEquals(ManualUpdateStatus.RECOGNIZED_NO_UPDATE,
            repository.checkManualUpdate(ManualUpdateRequest(app.packageName, code)).status)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun checksWithRollingBoundedConcurrency() = runTest {
        val count = UPDATE_CHECK_CONCURRENCY + 2
        val gates = List(count) { CompletableDeferred<Unit>() }
        val started = mutableListOf<Int>()
        var active = 0
        var peak = 0
        val repository = GooglePlayRepositoryAdapter(
            object : GooglePlayDelivery {
                override suspend fun queryVersion(packageName: String): GooglePlayVersion {
                    val index = packageName.substringAfterLast('.').toInt()
                    started.add(index)
                    active++
                    peak = maxOf(peak, active)
                    try { gates[index].await() } finally { active-- }
                    return GooglePlayVersion(packageName, 10)
                }
                override suspend fun resolve(packageName: String): GooglePlayRelease = error("unexpected delivery")
            },
            InstalledPackagesRepository { List(count) { InstalledPackage("com.example.$it", 10, false) } },
        ) { error("unexpected detail") }
        val pending = async { repository.checkUpdates() }
        runCurrent()
        assertEquals((0 until UPDATE_CHECK_CONCURRENCY).toList(), started)
        gates[1].complete(Unit)
        runCurrent()
        assertTrue(UPDATE_CHECK_CONCURRENCY in started)
        assertTrue(!gates[0].isCompleted)
        gates.forEach { it.complete(Unit) }
        assertTrue(pending.await().isEmpty())
        assertEquals(UPDATE_CHECK_CONCURRENCY, peak)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun cancellationPropagatesAndStopsWorkers() = runTest {
        val gate = CompletableDeferred<Unit>()
        var active = 0
        val repository = GooglePlayRepositoryAdapter(
            object : GooglePlayDelivery {
                override suspend fun queryVersion(packageName: String): GooglePlayVersion {
                    active++
                    try { gate.await() } finally { active-- }
                    return GooglePlayVersion(packageName, 10)
                }
                override suspend fun resolve(packageName: String): GooglePlayRelease = error("unexpected delivery")
            },
            InstalledPackagesRepository { List(UPDATE_CHECK_CONCURRENCY + 1) { InstalledPackage("com.example.$it", 10, false) } },
        ) { error("unexpected detail") }
        val pending = async { repository.checkUpdates() }
        runCurrent()
        assertEquals(UPDATE_CHECK_CONCURRENCY, active)
        pending.cancelAndJoin()
        assertEquals(0, active)
        assertFailsWith<CancellationException> { pending.await() }
    }

    @Test fun allFailuresPropagateButPartialFailuresKeepResults() = runTest {
        var allFail = true
        val repository = GooglePlayRepositoryAdapter(
            object : GooglePlayDelivery {
                override suspend fun queryVersion(packageName: String): GooglePlayVersion {
                    if (allFail || packageName.endsWith("bad")) error("lookup failed")
                    return GooglePlayVersion(packageName, 12)
                }
                override suspend fun resolve(packageName: String): GooglePlayRelease = error("unexpected delivery")
            },
            InstalledPackagesRepository { listOf(InstalledPackage("com.example.bad", 10, false), InstalledPackage(app.packageName, 10, false)) },
        ) { app }
        assertFailsWith<IllegalStateException> { repository.checkUpdates() }
        allFail = false
        assertEquals(listOf(app.packageName), repository.checkUpdates().map { it.packageName })
    }

    @Test fun historicalDownloadRequestsExactlyTheSelectedVersion() = runTest {
        val row = HistoricalVersion(
            app.appId, app.packageName, app.displayName, "", 8, "8.0", 8, 0, "", 0, 0, 0,
        )
        var returnedVersion = row.versionCode
        val repository = GooglePlayRepositoryAdapter(
            object : GooglePlayDelivery {
                override suspend fun queryVersion(packageName: String) = error("unexpected version check")
                override suspend fun resolve(packageName: String) = error("unexpected latest delivery")
                override suspend fun resolveVersion(packageName: String, versionCode: Long): GooglePlayRelease {
                    assertEquals(row.packageName, packageName)
                    assertEquals(row.versionCode, versionCode)
                    return release.copy(versionCode = returnedVersion)
                }
            },
            InstalledPackagesRepository { emptyList() },
        ) { error("unexpected detail") }
        val meta = repository.historicalDownloadMeta(row)
        assertEquals(8L, meta.versionCode)
        assertEquals("8.0", meta.versionName)
        assertEquals(listOf("", "split:config.en"), meta.parts.map { it.googleSplitId })
        returnedVersion = release.versionCode
        assertFailsWith<Exception> { repository.historicalDownloadMeta(row) }
    }

    @Test fun rejectsUnverifiableFilesAndStaleVersions() = runTest {
        val missingHash = release.copy(files = listOf(GooglePlayFile("base", 100, null, null, null)))
        assertFailsWith<Exception> { adapter(missingHash).downloadMeta(app) }
        assertFailsWith<Exception> { adapter(release.copy(packageName = "com.other.app")).downloadMeta(app) }
        assertFailsWith<Exception> { adapter(release.copy(files = release.files + release.files.first())).downloadMeta(app) }
        assertFailsWith<Exception> { adapter().downloadMeta(app.copy(versionCode = 11)) }
    }
}
