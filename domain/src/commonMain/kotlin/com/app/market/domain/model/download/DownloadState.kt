package com.app.market.domain.model.download

import com.app.market.domain.model.market.AppSource

data class DownloadState(
    val appId: Long,
    val packageName: String,
    val displayName: String,
    val progress: Int?,
    val phase: DownloadPhase = DownloadPhase.QUEUED,
    val savedPackageId: String? = null,
    val errorMessage: String = "",
    val icon: String = "",
    val versionName: String = "",
    val versionCode: Long = 0L,
    val source: AppSource? = null,
    val waitingForUnmetered: Boolean = false,
    val bytesPerSecond: Long = 0L,
    val ranges: List<DownloadRange> = emptyList(),
) {
    val isComplete: Boolean get() = phase == DownloadPhase.DOWNLOADED && savedPackageId != null
    val isPaused: Boolean get() = phase == DownloadPhase.PAUSED
    val isClearableTask: Boolean get() = savedPackageId == null && phase in setOf(
        DownloadPhase.QUEUED, DownloadPhase.DOWNLOADING, DownloadPhase.FINALIZING, DownloadPhase.PAUSED,
        DownloadPhase.FAILED,
    )
}

data class DownloadRange(val completed: Long, val length: Long, val retrying: Boolean) {
    val isComplete: Boolean get() = completed == length
}

enum class DownloadPhase {
    QUEUED,
    DOWNLOADING,
    /** 传输已结束，校验与落位（写安装会话 / 存公共下载目录副本）进行中。 */
    FINALIZING,
    PAUSED,
    INSTALLING,
    AWAITING_USER_ACTION,
    DOWNLOADED,
    FAILED,
}
