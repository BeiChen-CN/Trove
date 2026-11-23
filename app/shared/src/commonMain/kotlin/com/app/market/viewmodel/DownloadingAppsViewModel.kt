package com.app.market.viewmodel

import androidx.lifecycle.ViewModel
import com.app.market.domain.repository.AppLanguageRepository
import com.app.market.platform.AppStrings
import androidx.lifecycle.viewModelScope
import com.app.market.domain.model.download.DownloadPhase
import com.app.market.domain.model.download.DownloadState
import com.app.market.domain.model.download.DownloadTaskKey
import com.app.market.domain.model.download.taskKey
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.repository.DownloadRepository
import com.app.market.domain.repository.MarketSourceRepository
import com.app.market.domain.repository.UpdatePreferencesRepository
import com.app.market.platform.UiPlatform
import com.app.market.resources.Res
import com.app.market.resources.download_failed
import com.app.market.resources.download_resume_version_mismatch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

fun clearableTasks(tasks: Map<DownloadTaskKey, DownloadState>): Set<DownloadTaskKey> =
    tasks.filterValues { it.isClearableTask }.keys

fun clearablePackages(tasks: Map<DownloadTaskKey, DownloadState>): Set<String> =
    tasks.values.groupBy { it.packageName }
        .filterValues { states -> states.isNotEmpty() && states.all { it.isClearableTask } }
        .keys

fun canInstallTask(state: DownloadState, current: DownloadState?): Boolean =
    state.isComplete && current?.isComplete == true && current.taskKey == state.taskKey &&
        state.savedPackageId == current.savedPackageId

class DownloadingAppsViewModel(
    private val sources: MarketSourceRepository,
    private val prefs: UpdatePreferencesRepository,
    private val downloads: DownloadRepository,
    private val uiPlatform: UiPlatform,
    appLanguagePreferences: AppLanguageRepository? = null,
) : ViewModel() {
    private val strings = AppStrings(appLanguagePreferences)

    val downloadStates: StateFlow<Map<String, DownloadState>> = downloads.states
    val taskStates: StateFlow<Map<DownloadTaskKey, DownloadState>> = downloads.taskStates
    private val pendingResumes = mutableMapOf<DownloadTaskKey, Job>()
    private val _resumingTasks = MutableStateFlow<Set<DownloadTaskKey>>(emptySet())
    val resumingTasks: StateFlow<Set<DownloadTaskKey>> = _resumingTasks

    /** 任务记录里的下载地址可能已过期，恢复前重新拉取元数据；同版本任务会复用暂存数据续传。 */
    fun resume(state: DownloadState) {
        val key = state.taskKey
        if (state.phase !in setOf(DownloadPhase.PAUSED, DownloadPhase.FAILED) ||
            key in pendingResumes || taskStates.value[key]?.phase != state.phase) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val source = state.source
                    ?: prefs.searchSources.value.firstOrNull()
                    ?: AppSource.Default.first()
                runCatchingCancellable {
                    sources.downloadMeta(source, state.toAppInfo(source), state.displayName)
                }
                    .onSuccess {
                        currentCoroutineContext().ensureActive()
                        if (pendingResumes[key] === currentCoroutineContext()[Job] &&
                            taskStates.value[key]?.phase == state.phase
                        ) {
                            if (it.taskKey == key) downloads.start(it)
                            else uiPlatform.showToast(strings.getString(Res.string.download_resume_version_mismatch))
                        }
                    }
                    .onFailure { error ->
                        currentCoroutineContext().ensureActive()
                        if (pendingResumes[key] === currentCoroutineContext()[Job]) {
                            uiPlatform.showToast(error.message ?: strings.getString(Res.string.download_failed))
                        }
                    }
            } finally {
                if (pendingResumes[key] === currentCoroutineContext()[Job]) {
                    pendingResumes.remove(key)
                    _resumingTasks.value = pendingResumes.keys.toSet()
                }
            }
        }
        pendingResumes[key] = job
        _resumingTasks.value = pendingResumes.keys.toSet()
        job.start()
    }

    private fun cancelPendingResume(key: DownloadTaskKey) {
        pendingResumes.remove(key)?.cancel()
        _resumingTasks.value = pendingResumes.keys.toSet()
    }

    private fun cancelPendingResumes(packageName: String) {
        pendingResumes.keys.filter { it.packageName == packageName }.forEach(::cancelPendingResume)
    }

    fun installDownloaded(state: DownloadState) {
        val savedPackageId = state.savedPackageId ?: return
        if (canInstallTask(state, taskStates.value[state.taskKey])) {
            downloads.install(state.taskKey, savedPackageId)
        }
    }

    fun pause(key: DownloadTaskKey) {
        cancelPendingResume(key)
        downloads.cancel(key.packageName, key.versionCode)
    }

    /** 取消会结束任务并清理暂存文件，与仅暂停的 [pause] 不同。 */
    fun cancel(packageName: String) {
        cancelPendingResumes(packageName)
        downloads.clear(packageName)
    }

    fun cancel(key: DownloadTaskKey) {
        cancelPendingResume(key)
        downloads.clearTask(key)
    }

    fun pauseAll() {
        pendingResumes.keys.toList().forEach(::cancelPendingResume)
        taskStates.value.filterValues { it.phase == DownloadPhase.QUEUED || it.phase == DownloadPhase.DOWNLOADING }
            .keys.forEach { downloads.cancel(it.packageName, it.versionCode) }
    }

    fun resumeAll() {
        taskStates.value.values.filter { it.phase == DownloadPhase.PAUSED }.forEach(::resume)
    }

    fun cancelAll() {
        clearableTasks(taskStates.value).forEach(::cancel)
    }

    private fun DownloadState.toAppInfo(source: AppSource) = MarketAppInfo(
        appId = appId,
        packageName = packageName,
        displayName = displayName,
        publisherName = "",
        versionName = versionName,
        versionCode = versionCode,
        icon = icon,
        apkSize = 0L,
        ratingScore = 0.0,
        source = source,
    )
}
