package com.app.market.domain.repository

import kotlinx.coroutines.flow.StateFlow

const val DiagnosticLogRetentionDays = 7
const val DiagnosticLogFileKiB = 128
const val DiagnosticLogTotalMiB = 1

data class DiagnosticLogState(
    val ready: Boolean = false,
    val enabled: Boolean = false,
    val sizeBytes: Long = 0,
    val storageError: Boolean = false,
)

interface DiagnosticLogRepository {
    val state: StateFlow<DiagnosticLogState>
    suspend fun setEnabled(enabled: Boolean): Boolean
    suspend fun clear(): Boolean
}
