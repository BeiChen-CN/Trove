package com.app.market.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.market.domain.model.installed.InstalledPackage
import com.app.market.domain.model.update.IgnoredUpdate
import com.app.market.domain.repository.InstalledPackagesRepository
import com.app.market.domain.repository.UpdatePreferencesRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class IgnoredAppsUiState(
    val permanent: List<IgnoredUpdate> = emptyList(),
    val once: List<IgnoredUpdate> = emptyList(),
)

class IgnoredAppsViewModel(
    private val prefs: UpdatePreferencesRepository,
    private val installedPackages: InstalledPackagesRepository,
) : ViewModel() {

    val uiState: StateFlow<IgnoredAppsUiState> =
        combine(prefs.permanentIgnores, prefs.onceIgnores) { permanent, once ->
            IgnoredAppsUiState(permanent = permanent, once = once)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), IgnoredAppsUiState())

    internal suspend fun installedApps(): List<InstalledPackage> = installedPackages.installed()
        .sortedWith(compareBy<InstalledPackage> { it.displayName.ifBlank { it.packageName }.lowercase() }.thenBy { it.packageName })

    internal suspend fun addPermanent(app: InstalledPackage) {
        prefs.ignorePermanently(IgnoredUpdate(
            appId = 0L,
            packageName = app.packageName,
            displayName = app.displayName.ifBlank { app.packageName },
            versionName = app.versionName,
            versionCode = app.versionCode,
            icon = "",
            isSystemApp = app.isSystemApp,
        ))
    }

    fun removePermanent(packageName: String) {
        viewModelScope.launch { prefs.removePermanent(packageName) }
    }

    fun removeOnce(packageName: String) {
        viewModelScope.launch { prefs.removeOnce(packageName) }
    }
}
