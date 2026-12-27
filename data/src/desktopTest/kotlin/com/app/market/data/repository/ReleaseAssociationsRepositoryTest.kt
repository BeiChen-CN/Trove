package com.app.market.data.repository

import com.app.market.data.local.BackupPreferencesDataSource
import com.app.market.data.local.BooleanPreferenceKey
import com.app.market.data.local.PreferenceChanges
import com.app.market.data.local.StringPreferenceKey
import com.app.market.data.remote.releases.ReleaseApi
import com.app.market.domain.repository.InstalledRepoHintsRepository
import com.app.market.domain.repository.ReleaseAssociation
import com.app.market.domain.repository.ReleaseSubscriptionStatus
import com.app.market.domain.repository.SuggestedReleaseAssociation
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReleaseAssociationsRepositoryTest {
    @Test
    fun listsAssociationsAndRemovesLinkWithItsRules() = runTest {
        val preferences = SnapshotPreferences().apply {
            put(StringPreferenceKey("release_sources", "github.com.example.app"), "https://github.com/owner/app")
            put(StringPreferenceKey("release_sources", "gitlab.com.example.other"), "https://gitlab.com/group/app")
            put(StringPreferenceKey("release_sources", "unknown.token"), "not a repository")
            put(StringPreferenceKey("release_asset_filters", "github.owner/app#com.example.app"), "arm64")
            put(StringPreferenceKey("release_asset_filters", "github.owner/app#com.example.app!exclude"), "debug")
            put(StringPreferenceKey("release_asset_filters", "github.owner/app#owner"), "com.example.app")
            put(StringPreferenceKey("release_channels", "github.com.example.app"), "prerelease")
        }
        val repository = repository(preferences)
        assertEquals(
            listOf(
                ReleaseAssociation("com.example.app", "https://github.com/owner/app"),
                ReleaseAssociation("com.example.other", "https://gitlab.com/group/app"),
            ),
            repository.all(),
        )

        repository.remove("com.example.app", "https://github.com/owner/app")

        assertEquals(listOf(ReleaseAssociation("com.example.other", "https://gitlab.com/group/app")), repository.all())
        assertNull(preferences.read(StringPreferenceKey("release_sources", "github.com.example.app")))
        assertNull(preferences.read(StringPreferenceKey("release_asset_filters", "github.owner/app#com.example.app")))
        assertNull(preferences.read(StringPreferenceKey("release_asset_filters", "github.owner/app#com.example.app!exclude")))
        assertNull(preferences.read(StringPreferenceKey("release_asset_filters", "github.owner/app#owner")))
        assertNull(preferences.read(StringPreferenceKey("release_channels", "github.com.example.app")))
    }

    @Test
    fun diagnosisReportsArchivedMissingMovedAndEmptyRepositories() = runTest {
        val requests = mutableListOf<String>()
        val api = ReleaseApi(HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            requests += path
            when {
                path == "/repos/owner/app" -> respond("""{"archived":false,"full_name":"owner/app"}""")
                path == "/repos/owner/app/releases" -> respond(release("app-arm64.apk"))
                path == "/repos/owner/archived" -> respond("""{"archived":true,"full_name":"owner/archived"}""")
                path == "/repos/owner/old" -> respond("", HttpStatusCode.MovedPermanently,
                    headers = headersOf(HttpHeaders.Location, "https://api.github.com/repositories/99"))
                path == "/repositories/99" -> respond("""{"archived":false,"full_name":"owner/new"}""")
                path == "/repos/owner/new/releases" -> respond(release("app.apk"))
                path == "/repos/owner/new" -> respond("""{"archived":false,"full_name":"owner/new"}""")
                path == "/repos/owner/empty" -> respond("""{"archived":false,"full_name":"owner/empty"}""")
                path == "/repos/owner/empty/releases" -> respond(release("notes.txt"))
                path == "/repos/owner/gone" -> respond("{}", HttpStatusCode.NotFound)
                path == "/repos/owner/limited" -> respond("{}", HttpStatusCode.Forbidden)
                path.startsWith("/repos/owner/elsewhere") -> respond("", HttpStatusCode.MovedPermanently,
                    headers = headersOf(HttpHeaders.Location, "https://example.test/steal"))
                else -> error("Unexpected request $path")
            }
        }) { followRedirects = false })
        val repository = repository(SnapshotPreferences(), api)
        fun link(name: String) = ReleaseAssociation("com.example.$name", "https://github.com/owner/$name")

        suspend fun report(name: String) = repository.diagnose(link(name))

        assertEquals(ReleaseSubscriptionStatus.OK, report("app").status)
        assertEquals(ReleaseSubscriptionStatus.ARCHIVED, report("archived").status)
        assertEquals("owner/new", report("old").movedTo)
        assertEquals(ReleaseSubscriptionStatus.OK, report("old").status)
        assertEquals(ReleaseSubscriptionStatus.NO_MATCHING_APK, report("empty").status)
        assertEquals(ReleaseSubscriptionStatus.NOT_FOUND, report("gone").status)
        assertEquals(ReleaseSubscriptionStatus.RATE_LIMITED, report("limited").status)
        assertEquals(ReleaseSubscriptionStatus.NOT_FOUND, report("elsewhere").status)
        assertTrue(requests.none { it.contains("example.test") })
    }

    @Test
    fun movingKeepsFilenameRulesAndPointsAtTheNewRepository() = runTest {
        val preferences = SnapshotPreferences().apply {
            put(StringPreferenceKey("release_sources", "github.com.example.app"), "https://github.com/owner/old")
            put(StringPreferenceKey("release_asset_filters", "github.owner/old#com.example.app"), "arm64")
            put(StringPreferenceKey("release_asset_filters", "github.owner/old#com.example.app!exclude"), "debug")
            put(StringPreferenceKey("release_channels", "github.com.example.app"), "stable")
        }
        val repository = repository(preferences)
        val association = ReleaseAssociation("com.example.app", "https://github.com/owner/old")

        repository.moveTo(association, "https://github.com/owner/new")

        assertEquals(listOf(ReleaseAssociation("com.example.app", "https://github.com/owner/new")), repository.all())
        assertEquals("arm64", preferences.read(StringPreferenceKey("release_asset_filters", "github.owner/new#com.example.app")))
        assertEquals("debug", preferences.read(StringPreferenceKey("release_asset_filters", "github.owner/new#com.example.app!exclude")))
        assertNull(preferences.read(StringPreferenceKey("release_asset_filters", "github.owner/old#com.example.app")))
        assertEquals("stable", preferences.read(StringPreferenceKey("release_channels", "github.com.example.app")))
    }

    @Test
    fun discoversUnlinkedSuggestionsAndBindsOnAdd() = runTest {
        val preferences = SnapshotPreferences().apply {
            put(StringPreferenceKey("release_sources", "github.com.existing.app"), "https://github.com/owner/existing")
        }
        val hints = object : InstalledRepoHintsRepository {
            override val supported: Boolean = true
            override suspend fun discover() = listOf(
                SuggestedReleaseAssociation("com.existing.app", "Existing", "https://github.com/owner/existing"),
                SuggestedReleaseAssociation("com.new.app", "New App", "https://github.com/owner/new"),
            )
        }
        val repository = ReleaseAssociationsRepository(
            ReleaseApi(HttpClient(MockEngine { error("Unexpected request") })),
            "arm64-v8a",
            preferences,
            hints,
        )

        assertTrue(repository.canDiscoverSuggestions)
        assertEquals(
            listOf(SuggestedReleaseAssociation("com.new.app", "New App", "https://github.com/owner/new")),
            repository.discoverSuggestions(),
        )

        repository.add("com.new.app", "https://github.com/owner/new")
        assertTrue(repository.discoverSuggestions().isEmpty())
        assertEquals(
            listOf(
                ReleaseAssociation("com.existing.app", "https://github.com/owner/existing"),
                ReleaseAssociation("com.new.app", "https://github.com/owner/new"),
            ),
            repository.all(),
        )
    }

    private fun repository(preferences: SnapshotPreferences, api: ReleaseApi? = null) =
        ReleaseAssociationsRepository(api ?: ReleaseApi(HttpClient(MockEngine { error("Unexpected request") })), "arm64-v8a", preferences)

    private fun release(asset: String): String =
        """[{"id":5,"tag_name":"v2","prerelease":false,"assets":[${apk(asset)}]}]"""

    private fun apk(name: String): String =
        """{"name":"$name","size":10,"browser_download_url":"https://github.com/owner/app/releases/download/v2/$name"}"""
}

private class SnapshotPreferences : BackupPreferencesDataSource {
    private val strings = mutableMapOf<StringPreferenceKey, String>()
    override fun observe(key: StringPreferenceKey): Flow<String?> = flowOf(strings[key])
    override fun observe(key: BooleanPreferenceKey): Flow<Boolean> = flowOf(key.default)
    override suspend fun snapshot(namespace: String): Map<String, String> = strings.entries
        .filter { it.key.namespace == namespace }.associate { it.key.name to it.value }

    override suspend fun update(namespace: String, changes: PreferenceChanges) {
        changes.strings.forEach { (key, value) -> if (value == null) strings.remove(key) else strings[key] = value }
    }
}
