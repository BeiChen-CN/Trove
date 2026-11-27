package com.app.market.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.market.domain.repository.FavoriteApp
import com.app.market.domain.repository.FavoritesRepository
import com.app.market.domain.repository.ReleaseAssociation
import com.app.market.domain.repository.ReleaseAssociations
import com.app.market.domain.repository.ReleaseSubscriptionReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class FavoritesUiState(
    val favorites: List<FavoriteApp> = emptyList(),
    val associations: List<ReleaseAssociation> = emptyList(),
    /** 最近一次诊断的结论，按订阅条目索引。 */
    val reports: Map<ReleaseAssociation, ReleaseSubscriptionReport> = emptyMap(),
    val diagnosing: Boolean = false,
)

/** 收藏列表实时跟随存储；仓库订阅在进入页面和解除关联后刷新。 */
class FavoritesViewModel(
    private val favorites: FavoritesRepository,
    private val associations: ReleaseAssociations,
) : ViewModel() {
    private val subscriptions = MutableStateFlow<List<ReleaseAssociation>>(emptyList())
    private val reports = MutableStateFlow<Map<ReleaseAssociation, ReleaseSubscriptionReport>>(emptyMap())
    private val diagnosing = MutableStateFlow(false)

    val uiState: StateFlow<FavoritesUiState> = combine(favorites.favorites, subscriptions, reports, diagnosing) { apps, repos, results, busy ->
        FavoritesUiState(apps, repos, results, busy)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FavoritesUiState())

    init {
        refreshAssociations()
    }

    fun removeFavorite(app: FavoriteApp) = viewModelScope.launch { favorites.remove(app) }

    fun removeAssociation(association: ReleaseAssociation) = viewModelScope.launch {
        runCatchingCancellable { associations.remove(association.packageName, association.repository) }
        reports.value = reports.value - association
        refreshAssociations()
    }

    /** 逐条诊断，避免一次占满 GitHub 的匿名额度。 */
    fun diagnose() = viewModelScope.launch {
        if (!diagnosing.value) {
            diagnosing.value = true
            try {
                subscriptions.value.forEach { association ->
                    val report = runCatchingCancellable { associations.diagnose(association) }.getOrNull()
                    reports.value = if (report == null) reports.value - association else reports.value + (association to report)
                }
            } finally {
                diagnosing.value = false
            }
        }
    }

    fun moveTo(association: ReleaseAssociation, repository: String) = viewModelScope.launch {
        runCatchingCancellable { associations.moveTo(association, repository) }
        reports.value = emptyMap()
        refreshAssociations()
    }

    private fun refreshAssociations() = viewModelScope.launch {
        runCatchingCancellable { associations.all() }.onSuccess { subscriptions.value = it }
    }
}
