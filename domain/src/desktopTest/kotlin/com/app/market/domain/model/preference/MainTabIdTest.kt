package com.app.market.domain.model.preference

import com.app.market.domain.repository.MainTabId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MainTabIdTest {
    @Test
    fun downloadsCanBeHiddenAndLegacyTokensKeepTheirMeaning() {
        assertTrue(MainTabId.DOWNLOADS in MainTabId.Configurable)
        assertEquals(setOf(MainTabId.CATEGORY, MainTabId.UPDATES, MainTabId.DOWNLOADS), MainTabId.parse(null))
        assertEquals(emptySet(), MainTabId.parse(""))
        assertEquals(setOf(MainTabId.SEARCH, MainTabId.DOWNLOADS), MainTabId.parse("search,DOWNLOADS,unknown"))
        assertEquals("search,downloads", MainTabId.serialize(setOf(MainTabId.DOWNLOADS, MainTabId.SEARCH)))
        assertEquals(setOf(MainTabId.RECOMMENDATIONS), MainTabId.parse("recommendations,settings"))
        assertEquals("", MainTabId.serialize(setOf(MainTabId.SETTINGS)))
    }
}
