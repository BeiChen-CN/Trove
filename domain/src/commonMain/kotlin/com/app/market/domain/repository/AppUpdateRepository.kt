package com.app.market.domain.repository

import com.app.market.domain.model.update.AppUpdateInfo

/** Checks the project's own GitHub Releases feed for a newer Trove build. */
fun interface AppUpdateRepository {
    suspend fun latest(): AppUpdateInfo?

    /** [useMirror] 为 false 时始终返回官方地址；镜像未配置时两者相同。 */
    suspend fun resolveDownloadUrl(url: String, useMirror: Boolean = true): String = url

    suspend fun isMirrorConfigured(): Boolean = false
}
