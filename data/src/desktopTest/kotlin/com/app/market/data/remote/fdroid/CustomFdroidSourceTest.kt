package com.app.market.data.remote.fdroid

import com.app.market.data.repository.ReleaseTestPreferences
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.InstalledPackagesRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CustomFdroidSourceTest {
    @Test
    fun samePackageFromTwoRepositoriesKeepsItsOwnDetailAndDownloadRoute() = runTest {
        HttpClient(MockEngine { error("Unexpected request") }).use { http ->
            val factory = object : CustomFdroidApiFactory {
                override fun create(repository: com.app.market.domain.repository.CustomFdroidRepository): CustomFdroidApi {
                    val id = customFdroidRepositoryId(repository)
                    val config = FdroidApiConfig(repoBase = repository.url, source = AppSource.FDROID_CUSTOM,
                        indexedSearch = true, repositoryId = id)
                    val apk = FdroidFragmentVersion(versionName = "2", versionCode = 2, apkName = "/example.apk", apkSha256 = pin)
                    val cache = object : FdroidIndexCache {
                        override suspend fun summary() = FdroidIndexSummary(apps = mapOf(pkg to FdroidAppSummary(
                            displayName = "Example", latest = FdroidSummaryVersion(versionName = "2", versionCode = 2),
                        )))
                        override suspend fun fragment(packageName: String) = FdroidAppFragment(
                            packageName = packageName, name = mapOf("en-US" to "Example"), versions = listOf(apk),
                        )
                    }
                    return CustomFdroidApi(FdroidApi(http, config, cache)) { 1 }
                }
            }
            val source = CustomFdroidSource(ReleaseTestPreferences(), factory, InstalledPackagesRepository { emptyList() })
            val one = "https://one.example/repo"
            val two = "https://two.example/repo"
            source.add("$one?fingerprint=$pin", "")
            source.add(two, pin)
            val results = source.search("Example", 0).items
            assertEquals(setOf(one, two), results.map { it.openLink }.toSet())
            for (app in results) {
                assertEquals(app.openLink, source.detail(app.appId, pkg).app.openLink)
                assertEquals("${app.openLink}/example.apk", source.download(app).url)
                val history = source.history(app.appId, pkg, 0).items.single()
                assertEquals("${app.openLink}/example.apk", source.historicalDownload(history).url)
            }
            source.setEnabled(one, false)
            assertEquals(two, source.search("Example", 0).items.single().openLink)
            assertFailsWith<MarketException> { source.detail(results.first().appId, pkg) }
        }
    }

    @Test
    fun rejectsUnsignedEntryEvenWithExplicitlyConfiguredFingerprint() {
        val file = Files.createTempFile("fdroid-unsigned-entry", ".jar").toFile()
        try {
            JarOutputStream(file.outputStream()).use { jar ->
                jar.putNextEntry(JarEntry("entry.json"))
                jar.write("{}".encodeToByteArray())
                jar.closeEntry()
            }
            assertFailsWith<MarketException> { verifyFdroidEntry(file, pin) }
        } finally {
            file.delete()
        }
    }

    private companion object {
        val pin = "a".repeat(64)
        const val pkg = "org.example.app"
    }
}
