package com.app.market.data.local.cache

import com.app.market.domain.model.market.AppDetail
import com.app.market.domain.model.market.AppScreenshot
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.ScreenshotOrientation
import com.app.market.domain.model.preference.FdroidMirror
import com.app.market.domain.model.profile.MarketProfile
import com.app.market.domain.model.profile.OppoStoreRegion
import com.app.market.domain.model.profile.oppoRequestContext
import com.app.market.domain.repository.ProfileRepository
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppDetailCacheTest {
    @Test
    fun cachesOnlyDisplayFieldsAndKeepsRequestIdentitySeparate() = runBlocking {
        val store = TestPageContentStore()
        val cache = AppDetailCache(store, unusedProfiles(), { FdroidMirror.OFFICIAL }, isXiaomiAnonymous = true)
        val original = detail(AppSource.VIVO).copy(sameDeveloperApps = listOf(detail(AppSource.VIVO).app.copy(appId = 8)))
        val source = AppSource.TENCENT
        val online = original.copy(app = original.app.copy(source = source))
        assertEquals(online, cache.fetch(source, 7, PACKAGE, "id=$PACKAGE") { online })
        val restored = assertNotNull(cache.read(source, 7, PACKAGE, "id=$PACKAGE"))
        assertEquals(online.introduction, restored.introduction)
        assertEquals(online.screenshots, restored.screenshots)
        assertEquals(online.app.versionName, restored.app.versionName)
        assertEquals(online.app.ratingScore, restored.app.ratingScore)
        assertEquals(0L, restored.app.installedVersionCode)
        assertEquals(0L, restored.app.apkSize)
        assertEquals("", restored.app.openLink)
        assertEquals("", restored.sameDeveloperApps.single().installedBaseApkPath)
        val cachedJson = store.entries.values.single()
        assertTrue(listOf("installed", "local-path", "fixture-hash", "downloads.example", "apkSize", "deltaSize").none(cachedJson::contains))
        assertNull(cache.read(source, 7, PACKAGE, null))
        assertNull(cache.read(source, 8, PACKAGE, "id=$PACKAGE"))
        assertNull(cache.read(source, 7, "com.example.other", "id=$PACKAGE"))
        assertNull(cache.read(AppSource.TAPTAP, 7, PACKAGE, "id=$PACKAGE"))
        cache.fetch(source, 7, "com.example.other", null) { online }
        assertEquals(1, store.entries.size)
    }

    @Test
    fun gameSearchIdentityResolvesToRealPackageOnlyForMatchingGameId() = runBlocking {
        val cache = AppDetailCache(TestPageContentStore(), unusedProfiles(), { FdroidMirror.OFFICIAL }, true)
        val source = AppSource.GAME4399
        val game = detail(source)
        cache.fetch(source, 7, "com.game4399.app7", null) { game }
        assertEquals(PACKAGE, cache.read(source, 7, "com.game4399.app7", null)?.app?.packageName)
        cache.fetch(source, 8, "com.game4399.app8", null) { game }
        assertNull(cache.read(source, 8, "com.game4399.app8", null))
    }

    @Test
    fun pinsProfileRegionAndMirrorDuringRequestsAndIsolatesReads() = runBlocking {
        val store = TestPageContentStore()
        var profile = profile("CN")
        var region = OppoStoreRegion.CHINA
        var localeSuffix = ""
        val profiles = object : ProfileRepository by unusedProfiles() {
            override suspend fun load(appSource: AppSource) = profile
            override suspend fun currentOppoStoreRegion() = region
            override suspend fun oppoRequestContext(region: OppoStoreRegion) = region.oppoRequestContext().let {
                it.copy(locale = it.locale + localeSuffix)
            }
        }
        val scoped = AppDetailProfileRepository(profiles)
        var mirror = FdroidMirror.OFFICIAL
        val cache = AppDetailCache(store, profiles, { mirror }, isXiaomiAnonymous = true)
        cache.fetch(AppSource.OPPO, 7, PACKAGE, null) {
            profile = profile.copy(co = "MO")
            region = OppoStoreRegion.GLOBAL
            localeSuffix = "-new"
            assertEquals("CN", scoped.load(AppSource.OPPO).co)
            assertEquals(OppoStoreRegion.CHINA, scoped.currentOppoStoreRegion())
            assertEquals("zh-CN;CN", scoped.oppoRequestContext(OppoStoreRegion.CHINA).locale)
            detail(AppSource.OPPO)
        }
        assertNull(cache.read(AppSource.OPPO, 7, PACKAGE, null))
        profile = profile.copy(co = "CN")
        region = OppoStoreRegion.CHINA
        assertNull(cache.read(AppSource.OPPO, 7, PACKAGE, null))
        localeSuffix = ""
        assertNotNull(cache.read(AppSource.OPPO, 7, PACKAGE, null))

        cache.fetch(AppSource.FDROID, 7, PACKAGE, null) {
            mirror = FdroidMirror.NJU
            assertEquals(FdroidMirror.OFFICIAL, currentCoroutineContext()[AppDetailRequestScope]?.mirror)
            detail(AppSource.FDROID)
        }
        assertNull(cache.read(AppSource.FDROID, 7, PACKAGE, null))
        mirror = FdroidMirror.OFFICIAL
        assertTrue(cache.read(AppSource.FDROID, 7, PACKAGE, null) != null)
    }

    @Test
    fun skipsUnsafeSourcesAndPreservesOnlineFailuresAndCancellation() = runBlocking {
        val store = TestPageContentStore()
        val cache = AppDetailCache(store, unusedProfiles(), { FdroidMirror.OFFICIAL }, isXiaomiAnonymous = false)
        for (source in listOf(AppSource.GITHUB, AppSource.GITLAB, AppSource.GOOGLE, AppSource.SAMSUNG, AppSource.XIAOMI)) {
            val online = detail(source)
            assertEquals(online, cache.fetch(source, 7, PACKAGE, null) { online })
            assertNull(cache.read(source, 7, PACKAGE, null))
        }
        assertTrue(store.entries.isEmpty())
        val source = AppSource.TENCENT
        val online = detail(source)
        store.writeError = IllegalStateException("Cache disk failure")
        assertEquals(online, cache.fetch(source, 7, PACKAGE, null) { online })
        store.writeError = CancellationException("Cancelled cache write")
        assertFailsWith<CancellationException> { cache.fetch(source, 7, PACKAGE, null) { online } }
        store.writeError = null
        assertFailsWith<CancellationException> {
            cache.fetch(source, 7, PACKAGE, null) { throw CancellationException("Cancelled online request") }
        }
        cache.fetch(source, 7, PACKAGE, null) { online }
        assertFailsWith<IllegalStateException> { cache.fetch(source, 7, PACKAGE, null) { error("Unavailable") } }
        assertNotNull(cache.read(source, 7, PACKAGE, null))
        store.entries[store.entries.keys.single()] = "invalid JSON"
        assertNull(cache.read(source, 7, PACKAGE, null))
    }

    private fun unusedProfiles(): ProfileRepository = Proxy.newProxyInstance(
        ProfileRepository::class.java.classLoader,
        arrayOf(ProfileRepository::class.java),
    ) { _, method, _ -> error("Unexpected profile request ${method.name}") } as ProfileRepository

    private fun profile(country: String) = MarketProfile(
        co = country, la = "", lo = "", cpuArchitecture = "arm64", device = "", model = "",
        os = "", osV2 = "", androidVersion = "", sdk = "", resolution = "", densityDpi = "",
        densityScaleFactor = "", miuiBigVersionCode = "", miuiBigVersionName = "", osBigVersionCode = "",
        osBigVersionName = "", marketVersion = "", pageConfigVersion = "", webResVersion = "",
        hybridFrameworkVersion = "", buildId = "", instanceId = "", hasGMSCore = "", supportedIslandVersion = "",
    )

    private fun detail(source: AppSource) = AppDetail(
        app = MarketAppInfo(
            appId = 7, packageName = PACKAGE, displayName = "Example", publisherName = "Publisher", versionName = "2",
            versionCode = 2, icon = "https://example.com/icon", apkSize = 999, deltaSize = 888, ratingScore = 4.2,
            openLink = "https://downloads.example/app.apk", installedVersionName = "local-version", installedVersionCode = 1,
            installedOldApkHash = "fixture-hash", installedBaseApkPath = "/local-path/app.apk", installedSplits = "local-splits",
            isSystemApp = true, source = source,
        ),
        brief = "Brief", introduction = "Long description", changeLog = "Changes", category = "Tools", ageClassification = "12",
        downloadCount = 20, registrationNum = "", privacyUrl = "https://example.com/privacy",
        screenshots = listOf(AppScreenshot("https://example.com/screen", ScreenshotOrientation.PORTRAIT)),
        comments = emptyList(), sameDeveloperApps = emptyList(),
    )

    private companion object {
        const val PACKAGE = "com.example.app"
    }
}

internal class TestPageContentStore : PageContentStore {
    val entries = mutableMapOf<String, String>()
    var writeError: Exception? = null

    override suspend fun read(key: String): String? = entries[key]

    override suspend fun write(key: String, content: String) {
        writeError?.let { throw it }
        entries[key] = content
    }

    override suspend fun remove(key: String) {
        entries.remove(key)
    }
}
