package com.app.market.data.remote.fdroid

import com.app.market.data.local.BooleanPreferenceKey
import com.app.market.data.local.PreferenceChanges
import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.local.StringPreferenceKey
import com.app.market.di.dataModules
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.installed.InstalledPackage
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.preference.FdroidMirror
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateStatus
import com.app.market.domain.repository.FeaturePreferencesRepository
import com.app.market.domain.repository.InstalledPackagesRepository
import com.app.market.domain.repository.MarketSourceRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.koin.core.KoinApplication
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FdroidMirrorRoutingTest {
    @Test
    fun switchesLogicalSourceAndKeepsExplicitSourcesAndVerification() = runTest {
        val packageName = "com.example.app"
        val signer = "a".repeat(64)
        var installedSigner = signer
        val hash = "b".repeat(64)
        val archiveHash = "d".repeat(64)
        val client = HttpClient(MockEngine { request ->
            when {
                request.url.host == "search.f-droid.org" && request.url.encodedPath == "/api/search_apps" ->
                    respond("""{"apps":[{"url":"https://f-droid.org/en/packages/$packageName","name":"Official"}]}""")
                request.method == HttpMethod.Head && request.url.host == "f-droid.org" &&
                    request.url.encodedPath == "/repo/${packageName}_4.apk" ->
                    respond("", HttpStatusCode.NotFound)
                request.method == HttpMethod.Head && request.url.host == "f-droid.org" &&
                    request.url.encodedPath == "/archive/${packageName}_4.apk" ->
                    respond("", headers = headersOf(HttpHeaders.ContentLength, "1024"))
                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        })
        val preferences = MemoryPreferences()
        val graph = KoinApplication.init().modules(dataModules + module {
            single { client }
            single<CoroutineScope> { backgroundScope }
            single<PreferencesDataSource> { preferences }
            single<InstalledPackagesRepository> {
                InstalledPackagesRepository {
                    listOf(InstalledPackage(packageName, versionCode = 1, versionName = "1.0", isSystemApp = false,
                        signerSha256 = installedSigner))
                }
            }
            single<FdroidIndexCache> { mirrorIndex(packageName, "Official", 2, signer, hash) }
            single<FdroidIndexCache>(named("tuna")) { mirrorIndex(packageName, "TUNA", 3, signer, hash) }
            single<FdroidIndexCache>(named("nju")) { mirrorIndex(packageName, "NJU", 4, signer, hash) }
            single<FdroidIndexCache>(named("tuna-archive")) { mirrorIndex(packageName, "TUNA archive", 2, signer, archiveHash) }
            single<FdroidIndexCache>(named("nju-archive")) { mirrorIndex(packageName, "NJU archive", 3, signer, archiveHash) }
            single<FdroidIndexCache>(named("izzy")) { mirrorIndex(packageName, "Izzy", 5, signer, hash) }
        })
        try {
            val sources = graph.koin.get<MarketSourceRepository>()
            val features = graph.koin.get<FeaturePreferencesRepository>()
            val logical = AppSource.FDROID
            val official = sources.search(logical, packageName, 0).items.single()
            assertEquals("Official", official.displayName)
            assertEquals(logical, official.source)
            val officialHistory = sources.historicalVersions(logical, official.appId, packageName, 0).items.single()

            var previousHistory = officialHistory
            val delayedUpdates = sources.checkUpdatesFlow(logical)
            val request = ManualUpdateRequest(packageName, versionCode = 1)
            for ((mirror, base) in listOf(
                FdroidMirror.TUNA to "https://mirrors.tuna.tsinghua.edu.cn/fdroid",
                FdroidMirror.NJU to "https://mirrors.nju.edu.cn/fdroid",
            )) {
                features.setFdroidMirror(mirror)
                val result = sources.search(logical, packageName, 0).items.single()
                assertEquals(mirror.name, result.displayName)
                assertEquals(logical, result.source)
                assertEquals(official.appId, result.appId)
                assertEquals(official.openLink, result.openLink)
                if (mirror == FdroidMirror.TUNA) assertEquals("TUNA", delayedUpdates.first().single().displayName)
                val detail = sources.appDetail(logical, result.appId, packageName).app
                assertEquals(detail.versionCode, result.versionCode)
                assertEquals(logical, detail.source)
                val apk = "$base/repo/${packageName}_${detail.versionCode}.apk"
                val download = sources.downloadMeta(logical, detail)
                assertEquals(apk, download.url)
                assertEquals(logical, download.source)
                assertEquals(hash, download.parts.single().hash)
                assertEquals(apk, sources.downloadUpdateMeta(logical, detail).url)

                val history = sources.historicalVersions(logical, detail.appId, packageName, 0).items.single()
                assertEquals(apk, history.downloadUrl)
                assertEquals(apk, sources.historicalDownloadMeta(logical, history).url)
                val archive = sources.historicalDownloadMeta(logical, previousHistory)
                assertEquals("$base/archive/${packageName}_${previousHistory.versionCode}.apk", archive.url)
                assertEquals(archiveHash, archive.parts.single().hash)
                assertEquals(logical, archive.source)
                previousHistory = history

                val update = sources.checkUpdatesFlow(logical).first().single()
                assertEquals(detail.versionCode, update.versionCode)
                assertEquals(logical, update.source)
                assertEquals(ManualUpdateStatus.UPDATE_AVAILABLE, sources.checkManualUpdate(logical, request).status)
                installedSigner = "c".repeat(64)
                assertTrue(sources.checkUpdatesFlow(logical).first().isEmpty())
                assertEquals(ManualUpdateStatus.RECOGNIZED_NO_UPDATE, sources.checkManualUpdate(logical, request).status)
                installedSigner = signer
            }

            val explicitTuna = sources.search(AppSource.FDROID_TUNA, packageName, 0).items.single()
            assertEquals(AppSource.FDROID_TUNA, explicitTuna.source)
            assertEquals("TUNA", explicitTuna.displayName)
            assertFailsWith<MarketException> { sources.historicalDownloadMeta(AppSource.FDROID_TUNA, officialHistory) }
            val izzy = sources.search(AppSource.IZZYONDROID, packageName, 0).items.single()
            assertEquals(AppSource.IZZYONDROID, izzy.source)
            assertEquals("Izzy", izzy.displayName)

            features.setFdroidMirror(FdroidMirror.OFFICIAL)
            assertEquals(official, sources.search(logical, packageName, 0).items.single())
            assertEquals("https://f-droid.org/repo/${packageName}_2.apk", officialHistory.downloadUrl)
            assertEquals("https://mirrors.nju.edu.cn/fdroid/repo/${packageName}_4.apk", previousHistory.downloadUrl)
            val officialArchive = sources.historicalDownloadMeta(logical, previousHistory)
            assertEquals("https://f-droid.org/archive/${packageName}_4.apk", officialArchive.url)
            assertEquals(1_024L, officialArchive.size)
            assertEquals(logical, officialArchive.source)
        } finally {
            graph.close()
            client.close()
        }
    }

    private fun mirrorIndex(packageName: String, name: String, versionCode: Long, signer: String, hash: String): FdroidIndexCache {
        val apk = "/${packageName}_$versionCode.apk"
        val summary = FdroidIndexSummary(apps = mapOf(packageName to FdroidAppSummary(
            displayName = name,
            preferredSigner = signer,
            latest = FdroidSummaryVersion(versionCode = versionCode, apkName = apk, signers = listOf(signer)),
        )))
        val fragment = FdroidAppFragment(
            packageName = packageName,
            name = mapOf("en-US" to name),
            preferredSigner = signer,
            versions = listOf(FdroidFragmentVersion(
                versionCode = versionCode, apkName = apk, apkSha256 = hash, apkSize = 1_024, signers = listOf(signer),
            )),
        )
        return object : FdroidIndexCache {
            override suspend fun summary() = summary
            override suspend fun fragment(packageName: String) = fragment.takeIf { it.packageName == packageName }
        }
    }

    private class MemoryPreferences : PreferencesDataSource {
        private val strings = ConcurrentHashMap<StringPreferenceKey, MutableStateFlow<String?>>()
        private val booleans = ConcurrentHashMap<BooleanPreferenceKey, MutableStateFlow<Boolean>>()
        override fun observe(key: StringPreferenceKey) = strings.computeIfAbsent(key) { MutableStateFlow(null) }
        override fun observe(key: BooleanPreferenceKey) = booleans.computeIfAbsent(key) { MutableStateFlow(it.default) }
        override suspend fun update(namespace: String, changes: PreferenceChanges) {
            changes.strings.forEach { (key, value) -> observe(key).value = value }
            changes.booleans.forEach { (key, value) -> observe(key).value = value ?: key.default }
        }
    }
}
