package com.app.market.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPart
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.update.AppUpdateInfo
import com.app.market.domain.repository.AppUpdateRepository
import com.app.market.domain.repository.DownloadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import misc.VersionInfo

data class AppUpdateUiState(
    val checking: Boolean = false,
    val dialogVisible: Boolean = false,
    val update: AppUpdateInfo? = null,
    val upToDate: Boolean = false,
    val error: String = "",
    val started: Boolean = false,
    /** 已配置 GitHub 下载镜像时，弹窗同时提供官方直连。 */
    val mirrorConfigured: Boolean = false,
)

/** Checks the app's own GitHub release and starts a self-update download. */
const val APP_UPDATE_ERROR_FALLBACK = "__trove_app_update_error_fallback__"

class AppUpdateViewModel(
    private val repository: AppUpdateRepository,
    private val downloads: DownloadRepository,
) : ViewModel() {
    private var state = AppUpdateUiState()
    private val mutableState = kotlinx.coroutines.flow.MutableStateFlow(state)
    val uiState = mutableState

    private var launchChecked = false

    fun check() {
        if (state.checking) return
        state = state.copy(checking = true, dialogVisible = false, update = null, upToDate = false, error = "", started = false)
        mutableState.value = state
        viewModelScope.launch {
            try {
                val info = repository.latest()
                val hasUpdate = info != null && info.versionCode > VersionInfo.VERSION_CODE
                state = state.copy(
                    checking = false,
                    dialogVisible = true,
                    update = info.takeIf { hasUpdate },
                    upToDate = !hasUpdate,
                    mirrorConfigured = repository.isMirrorConfigured(),
                )
                mutableState.value = state
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                state = state.copy(
                    checking = false,
                    dialogVisible = true,
                    error = error.message.orEmpty().ifBlank { APP_UPDATE_ERROR_FALLBACK },
                )
                mutableState.value = state
            }
        }
    }

    /** 启动时的静默检查：只有发现新版本才弹窗，已是最新或检查失败都不打扰。 */
    fun checkOnLaunch() {
        if (launchChecked) return
        launchChecked = true
        viewModelScope.launch {
            try {
                val info = repository.latest()
                if (info != null && info.versionCode > VersionInfo.VERSION_CODE) {
                    state = state.copy(update = info, upToDate = false, dialogVisible = true, mirrorConfigured = repository.isMirrorConfigured())
                    mutableState.value = state
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 静默检查：网络或额度问题留到用户在「关于」页手动检查时再提示。
            }
        }
    }

    fun dismiss() {
        state = state.copy(dialogVisible = false)
        mutableState.value = state
    }

    fun startUpdate(useMirror: Boolean = true) {
        val info = state.update ?: return
        viewModelScope.launch {
            val url = repository.resolveDownloadUrl(info.downloadUrl, useMirror)
            val meta = DownloadMeta(
                appId = 0L,
                packageName = VersionInfo.PACKAGE_NAME,
                displayName = VersionInfo.APP_NAME,
                versionName = info.versionName,
                versionCode = info.versionCode,
                url = url,
                size = info.size,
                parts = listOf(DownloadPart(info.assetName, "base", url, info.size)),
                changeLog = info.changelog,
                source = AppSource.GITHUB,
            )
            downloads.start(meta, installAfterDownload = true)
            state = state.copy(dialogVisible = false, started = true)
            mutableState.value = state
        }
    }

    fun consumeStarted() {
        state = state.copy(started = false)
        mutableState.value = state
    }
}
