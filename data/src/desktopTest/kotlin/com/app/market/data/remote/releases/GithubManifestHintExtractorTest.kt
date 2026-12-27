package com.app.market.data.remote.releases

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GithubManifestHintExtractorTest {
    @Test
    fun extractsExplicitOwnerRepoLiteralAndPrefersExplicitKey() {
        val hint = extractGithubRepoHint(
            mapOf(
                "homepage" to "https://github.com/other/fallback",
                "github_repo" to "BeiChen-CN/Trove.git",
            ),
        )
        assertEquals("https://github.com/BeiChen-CN/Trove", hint)
    }

    @Test
    fun extractsFromUrlsAndFallbackMetadataValues() {
        assertEquals(
            "https://github.com/owner/app",
            extractGithubRepoHint(mapOf("source_url" to "https://github.com/owner/app/releases/latest")),
        )
        assertEquals(
            "https://github.com/owner/repo-name",
            extractGithubRepoHint(mapOf("custom.meta" to "Check https://www.github.com/owner/repo-name.git for source")),
        )
    }

    @Test
    fun rejectsReservedPathsMalformedValuesAndNonGithubHosts() {
        assertNull(extractGithubRepoHint(mapOf("homepage" to "https://github.com/topics/android")))
        assertNull(extractGithubRepoHint(mapOf("homepage" to "https://github.com/sponsors/someone")))
        assertNull(extractGithubRepoHint(mapOf("github_repo" to "not-a-repo")))
        assertNull(extractGithubRepoHint(mapOf("custom" to "https://example.com/owner/repo")))
        assertNull(extractGithubRepoHint(emptyMap()))
    }
}
