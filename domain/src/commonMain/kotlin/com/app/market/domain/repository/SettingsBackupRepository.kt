package com.app.market.domain.repository

const val SettingsBackupMaxBytes = 512 * 1024

data class SettingsBackupPreview(val additions: Int, val conflicts: Int) {
    val changes: Int get() = additions + conflicts
}

interface SettingsBackupRepository {
    suspend fun export(): String
    suspend fun preview(text: String): SettingsBackupPreview
    suspend fun restore(text: String, replaceConflicts: Boolean): Int
}
