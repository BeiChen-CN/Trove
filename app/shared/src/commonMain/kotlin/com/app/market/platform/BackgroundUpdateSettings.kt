package com.app.market.platform

import kotlinx.coroutines.flow.StateFlow

data class BackgroundUpdatePolicy(val enabled: Boolean = false, val unmeteredOnly: Boolean = true)

interface BackgroundUpdateSettings {
    val policy: StateFlow<BackgroundUpdatePolicy>
    fun save(policy: BackgroundUpdatePolicy): Boolean
}
