package com.app.market.domain.repository

import kotlinx.coroutines.flow.Flow

data class CustomFdroidRepository(
    val url: String,
    val fingerprint: String,
    val enabled: Boolean = true,
)

interface CustomFdroidRepositories {
    val repositories: Flow<List<CustomFdroidRepository>>
    suspend fun add(url: String, fingerprint: String)
    suspend fun setEnabled(url: String, enabled: Boolean)
    suspend fun remove(url: String)
    suspend fun sync(url: String): Int
}
