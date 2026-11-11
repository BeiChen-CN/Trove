package com.app.market.ui.screen

import com.app.market.domain.model.preference.HomePage
import com.app.market.domain.repository.MainTabId
import kotlin.test.Test
import kotlin.test.assertEquals

class VisibleHomeTest {
    @Test
    fun hidingDownloadsSelectsAnAvailableHome() {
        val hidden = setOf(MainTabId.DOWNLOADS, MainTabId.RECOMMENDATIONS)
        assertEquals(HomePage.UPDATES to hidden, resolveVisibleHome(HomePage.DOWNLOADS, hidden, true))
        assertEquals(HomePage.SEARCH to hidden, resolveVisibleHome(HomePage.DOWNLOADS, hidden, false))
    }

    @Test
    fun restoresRecommendationWhenNoHomeCandidateIsVisible() {
        val hidden = setOf(MainTabId.DOWNLOADS, MainTabId.RECOMMENDATIONS, MainTabId.SEARCH)
        assertEquals(
            HomePage.RECOMMENDATIONS to (hidden - MainTabId.RECOMMENDATIONS),
            resolveVisibleHome(HomePage.DOWNLOADS, hidden, false),
        )
    }

    @Test
    fun keepsAnAlreadyVisibleHome() {
        val hidden = setOf(MainTabId.SEARCH)
        assertEquals(HomePage.DOWNLOADS to hidden, resolveVisibleHome(HomePage.DOWNLOADS, hidden, true))
    }
}
