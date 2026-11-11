package com.app.market.domain.repository

import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadState
import com.app.market.domain.model.download.DownloadTaskKey
import com.app.market.domain.model.install.DeltaFallback
import com.app.market.domain.model.install.InstallUserAction
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

interface DownloadRepository {
    val states: StateFlow<Map<String, DownloadState>>
    val taskStates: StateFlow<Map<DownloadTaskKey, DownloadState>>
    val installedPackages: SharedFlow<String>
    val deltaFallbacks: SharedFlow<DeltaFallback>
    val pendingUserAction: StateFlow<InstallUserAction?>
    fun start(meta: DownloadMeta, installAfterDownload: Boolean = true)
    fun install(packageName: String)
    /** 仅安装仍与指定任务关联的保存包；过期请求应被忽略。 */
    fun install(key: DownloadTaskKey, savedPackageId: String) = Unit
    fun cancel(packageName: String)
    fun cancel(packageName: String, versionCode: Long)
    fun clear(packageName: String)
    /** 仅移除指定键中尚未完成且没有已保存包的任务；平台在同步边界内重新检查。 */
    fun clearTask(key: DownloadTaskKey) = Unit
    fun consumePendingUserAction()
}
