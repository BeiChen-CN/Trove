package com.app.market.ui.screen

import com.app.market.domain.model.market.MarketAppInfo
import kotlin.test.Test
import kotlin.test.assertEquals

class UpdatesPartitionTest {
    @Test
    fun splitsUserAndSystemAppsWhilePreservingOrder() {
        val updates = listOf(
            app("com.user.one", isSystem = false),
            app("com.sys.one", isSystem = true),
            app("com.user.two", isSystem = false),
            app("com.sys.two", isSystem = true),
        )
        val (user, system) = partitionUpdatesByType(updates)
        assertEquals(listOf("com.user.one", "com.user.two"), user.map { it.packageName })
        assertEquals(listOf("com.sys.one", "com.sys.two"), system.map { it.packageName })
    }

    @Test
    fun handlesAllUserOrAllSystemOrEmptyLists() {
        assertEquals(emptyList<MarketAppInfo>() to emptyList<MarketAppInfo>(), partitionUpdatesByType(emptyList()))
        val onlyUser = listOf(app("com.user.only", isSystem = false))
        assertEquals(onlyUser to emptyList(), partitionUpdatesByType(onlyUser))
        val onlySystem = listOf(app("com.sys.only", isSystem = true))
        assertEquals(emptyList<MarketAppInfo>() to onlySystem, partitionUpdatesByType(onlySystem))
    }

    private fun app(pkg: String, isSystem: Boolean) = MarketAppInfo(
        appId = 1L,
        packageName = pkg,
        displayName = pkg,
        publisherName = "",
        versionName = "1.0",
        versionCode = 1L,
        icon = "",
        apkSize = 100L,
        ratingScore = 0.0,
        isSystemApp = isSystem,
    )
}
