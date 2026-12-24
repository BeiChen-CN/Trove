package com.app.market.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import com.app.market.domain.repository.AppLanguageRepository
import com.app.market.platform.AppStrings
import androidx.lifecycle.viewModelScope
import com.app.market.domain.exception.ReleaseAssetFilterException
import com.app.market.resources.release_filter_no_match
import com.app.market.domain.model.download.DownloadState
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateStatus
import com.app.market.domain.model.update.aggregateManualUpdate
import com.app.market.domain.model.update.UpdateSourceTimeoutException
import com.app.market.domain.model.update.DisabledUpdateSourceException
import com.app.market.domain.repository.FeaturePreferencesRepository
import com.app.market.domain.repository.updateSelectionPolicy
import com.app.market.domain.repository.DownloadRepository
import com.app.market.domain.repository.MarketSourceRepository
import com.app.market.domain.repository.UpdatePreferencesRepository
import com.app.market.resources.Res
import com.app.market.resources.download_failed
import com.app.market.resources.request_failed
import com.app.market.resources.manual_update_required
import com.app.market.resources.source_timeout
import com.app.market.resources.pinned_source_disabled_hint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class ManualUpdateUiState(
    val packageName: String = "",
    val versionCode: String = "",
    val loading: Boolean = false,
    val errorMessage: String = "",
    val result: MarketAppInfo? = null,
    /** The server returned no downloadable APK for this version (shown as "服务器未开放该版本 APK"). */
    val noApk: Boolean = false,
    /** When [noApk], whether the server at least recognized the package (adds an explanatory line). */
    val recognizedNoUpdate: Boolean = false,
)

class ManualUpdateViewModel(
    private val sources: MarketSourceRepository,
    private val prefs: UpdatePreferencesRepository,
    private val downloads: DownloadRepository,
    private val features: FeaturePreferencesRepository,
    appLanguagePreferences: AppLanguageRepository? = null,
) : ViewModel() {
    private val strings = AppStrings(appLanguagePreferences)

    private val _uiState = MutableStateFlow(ManualUpdateUiState())
    val uiState: StateFlow<ManualUpdateUiState> = _uiState.asStateFlow()
    val downloadStates: StateFlow<Map<String, DownloadState>> = downloads.states
    private val pendingDownloads = mutableSetOf<String>()

    fun setPackageName(value: String) = _uiState.update { it.copy(packageName = value.trim()) }
    fun setVersionCode(value: String) = _uiState.update { it.copy(versionCode = value.filter(Char::isDigit)) }

    fun check() {
        val state = _uiState.value
        if (state.loading) return
        val packageName = state.packageName.trim()
        val versionCode = state.versionCode.toLongOrNull()
        if (packageName.isBlank() || versionCode == null) {
            viewModelScope.launch {
                val message = strings.getString(Res.string.manual_update_required)
                _uiState.update {
                    it.copy(errorMessage = message, result = null, noApk = false, recognizedNoUpdate = false)
                }
            }
            return
        }
        _uiState.update {
            it.copy(loading = true, errorMessage = "", result = null, noApk = false, recognizedNoUpdate = false)
        }
        viewModelScope.launch {
            runCatchingCancellable {
                if (features.settings.value.aggregateUpdates) return@runCatchingCancellable sources.aggregateManualUpdate(
                    ManualUpdateRequest(packageName = packageName, versionCode = versionCode),
                    sources = features.settings.value.aggregateSources.toList(),
                    policy = features.settings.value.updateSelectionPolicy,
                    timeoutMillis = features.settings.value.aggregateSourceTimeoutSeconds.coerceIn(15, 300).toLong() * 1_000,
                )
                sources.checkManualUpdate(
                    source = prefs.updateSource.value, request = ManualUpdateRequest(
                        packageName = packageName,
                        versionCode = versionCode,
                    )
                )
            }.onSuccess { result ->
                when (result.status) {
                    ManualUpdateStatus.UPDATE_AVAILABLE -> _uiState.update {
                        it.copy(loading = false, result = result.app, noApk = false, recognizedNoUpdate = false, errorMessage = "")
                    }
                    // No target version and no update item — say so plainly.
                    ManualUpdateStatus.RECOGNIZED_NO_UPDATE -> _uiState.update {
                        it.copy(loading = false, result = null, noApk = true, recognizedNoUpdate = true, errorMessage = "")
                    }

                    ManualUpdateStatus.NOT_FOUND -> _uiState.update {
                        it.copy(loading = false, result = null, noApk = true, recognizedNoUpdate = false, errorMessage = "")
                    }
                }
            }.onFailure { error ->
                val message = when (error) {
                    is ReleaseAssetFilterException -> strings.getString(Res.string.release_filter_no_match)
                    is UpdateSourceTimeoutException -> strings.getString(Res.string.source_timeout)
                    is DisabledUpdateSourceException -> strings.getString(Res.string.pinned_source_disabled_hint)
                    else -> error.message ?: strings.getString(Res.string.request_failed)
                }
                _uiState.update {
                    it.copy(
                        loading = false,
                        errorMessage = message,
                        result = null,
                        noApk = false,
                        recognizedNoUpdate = false,
                    )
                }
            }
        }
    }

    fun download(app: MarketAppInfo) {
        if (!pendingDownloads.add(app.packageName)) return
        viewModelScope.launch {
            try {
                runCatchingCancellable {
                    sources.downloadUpdateMeta(app.source, app)
                }.onSuccess { downloads.start(it) }.onFailure { error ->
                    val message = if (error is ReleaseAssetFilterException) strings.getString(Res.string.release_filter_no_match) else error.message ?: strings.getString(Res.string.download_failed)
                    _uiState.update { it.copy(errorMessage = message) }
                }
            } finally {
                pendingDownloads.remove(app.packageName)
            }
        }
    }

    fun installDownloaded(packageName: String) = downloads.install(packageName)
    fun cancelDownload(packageName: String) = downloads.cancel(packageName)
    fun clearDownload(packageName: String) = downloads.clear(packageName)
}
