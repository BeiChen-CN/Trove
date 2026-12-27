package com.app.market.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.repository.FavoriteApp
import com.app.market.domain.repository.ReleaseSubscriptionReport
import com.app.market.domain.repository.ReleaseSubscriptionStatus
import com.app.market.resources.subscriptions_bind
import com.app.market.resources.subscriptions_diagnose
import com.app.market.resources.subscriptions_diagnosing
import com.app.market.resources.subscriptions_scan_apps
import com.app.market.resources.subscriptions_scanning_apps
import com.app.market.resources.subscriptions_suggestions_empty
import com.app.market.resources.subscriptions_suggestions_title
import com.app.market.resources.subscription_moved
import com.app.market.resources.subscription_status_ok
import com.app.market.resources.subscription_status_no_matching_apk
import com.app.market.resources.subscription_status_archived
import com.app.market.resources.subscription_status_not_found
import com.app.market.resources.subscription_status_rate_limited
import com.app.market.resources.subscription_status_failed
import com.app.market.resources.Res
import com.app.market.resources.favorites_remove
import com.app.market.resources.favorites_subscriptions
import com.app.market.resources.favorites_subscriptions_empty
import com.app.market.resources.favorites_title
import com.app.market.resources.favorites_apps
import com.app.market.resources.favorites_apps_empty
import com.app.market.ui.component.AppIcon
import com.app.market.ui.component.AppTextButton
import com.app.market.ui.component.AppCard
import com.app.market.ui.component.CardSegmentContainer
import com.app.market.ui.component.MarketScaffold
import com.app.market.ui.component.PageVerticalPadding
import com.app.market.ui.component.SectionTitle
import com.app.market.ui.util.appDisplayName
import org.jetbrains.compose.resources.StringResource
import com.app.market.viewmodel.FavoritesViewModel
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/** 收藏的应用与 GitHub / GitLab 仓库订阅集中在此管理。 */
@Composable
fun FavoritesScreen(
    viewModel: FavoritesViewModel,
    onOpenDetail: (FavoriteApp) -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val appsTitle = stringResource(Res.string.favorites_apps)
    val subscriptionsTitle = stringResource(Res.string.favorites_subscriptions)
    val suggestionsTitle = stringResource(Res.string.subscriptions_suggestions_title)
    val removeText = stringResource(Res.string.favorites_remove)
    val bindText = stringResource(Res.string.subscriptions_bind)

    MarketScaffold(title = stringResource(Res.string.favorites_title), onBack = onBack) { innerPadding, backdropModifier, scrollBehavior ->
        val layoutDirection = LocalLayoutDirection.current
        LazyColumn(
            modifier = Modifier.fillMaxSize().then(backdropModifier).scrollEndHaptic().overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                start = innerPadding.calculateStartPadding(layoutDirection),
                end = innerPadding.calculateEndPadding(layoutDirection),
                top = innerPadding.calculateTopPadding() + PageVerticalPadding,
                bottom = innerPadding.calculateBottomPadding() + PageVerticalPadding,
            ),
        ) {
            item(key = "favorites-title") { SectionTitle(text = appsTitle, topPadding = 0.dp) }
            if (state.favorites.isEmpty()) {
                emptyCard("favorites-empty", Res.string.favorites_apps_empty)
            } else {
                itemsIndexed(state.favorites, key = { _, app -> "${app.source.token}:${app.appId}:${app.packageName}" }) { index, app ->
                    CardSegmentContainer(isFirst = index == 0, isLast = index == state.favorites.lastIndex,
                        modifier = Modifier.animateItem(placementSpec = null)) {
                        FavoriteRow(
                            icon = app.icon,
                            title = appDisplayName(app.displayName, app.source),
                            subtitle = if (app.openLink.isNotBlank()) app.openLink else app.packageName,
                            onClick = { onOpenDetail(app) },
                            onRemove = { viewModel.removeFavorite(app) },
                            removeText = removeText,
                        )
                    }
                }
            }
            item(key = "subscriptions-title") { SectionTitle(text = subscriptionsTitle) }
            if (state.associations.isNotEmpty() || state.canScanHints) {
                item(key = "subscriptions-actions") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.associations.isNotEmpty()) {
                            AppTextButton(
                                text = stringResource(if (state.diagnosing) Res.string.subscriptions_diagnosing else Res.string.subscriptions_diagnose),
                                enabled = !state.diagnosing,
                                onClick = viewModel::diagnose,
                            )
                        }
                        if (state.canScanHints) {
                            AppTextButton(
                                text = stringResource(if (state.scanningHints) Res.string.subscriptions_scanning_apps else Res.string.subscriptions_scan_apps),
                                enabled = !state.scanningHints,
                                onClick = viewModel::scanSuggestions,
                            )
                        }
                    }
                }
            }
            if (state.associations.isEmpty()) {
                emptyCard("subscriptions-empty", Res.string.favorites_subscriptions_empty)
            } else {
                itemsIndexed(state.associations, key = { _, it -> "${it.repository}#${it.packageName}" }) { index, association ->
                    CardSegmentContainer(isFirst = index == 0, isLast = index == state.associations.lastIndex,
                        modifier = Modifier.animateItem(placementSpec = null)) {
                        Column {
                            FavoriteRow(
                                icon = "",
                                title = association.packageName,
                                subtitle = association.repository,
                                onClick = null,
                                onRemove = { viewModel.removeAssociation(association) },
                                removeText = removeText,
                            )
                            state.reports[association]?.let { report ->
                                Column(
                                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = subscriptionStatus(report),
                                        style = MiuixTheme.textStyles.body2,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                    val moved = report.movedTo
                                    if (moved.isNotBlank()) {
                                        val origin = Regex("^https://[^/]+").find(association.repository)?.value.orEmpty()
                                        AppTextButton(
                                            text = stringResource(Res.string.subscription_moved, moved),
                                            enabled = origin.isNotEmpty(),
                                            onClick = { viewModel.moveTo(association, "$origin/$moved") },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (state.hintsScanned || state.suggestions.isNotEmpty()) {
                item(key = "suggestions-title") { SectionTitle(text = suggestionsTitle) }
                if (state.suggestions.isEmpty()) {
                    emptyCard("suggestions-empty", Res.string.subscriptions_suggestions_empty)
                } else {
                    itemsIndexed(state.suggestions, key = { _, it -> "hint:${it.packageName}" }) { index, suggestion ->
                        CardSegmentContainer(
                            isFirst = index == 0,
                            isLast = index == state.suggestions.lastIndex,
                            modifier = Modifier.animateItem(placementSpec = null),
                        ) {
                            FavoriteRow(
                                icon = "",
                                title = suggestion.displayName,
                                subtitle = "${suggestion.packageName}\n${suggestion.repository}",
                                onClick = null,
                                onRemove = { viewModel.addSuggestion(suggestion) },
                                removeText = bindText,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.emptyCard(key: String, hint: StringResource) {
    item(key = key) {
        AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Text(
                text = stringResource(hint),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                style = MiuixTheme.textStyles.main,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Composable
private fun FavoriteRow(
    icon: String,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)?,
    onRemove: () -> Unit,
    removeText: String,
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        if (icon.isNotEmpty()) AppIcon(url = icon, contentDescription = null, size = 48.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MiuixTheme.textStyles.headline1, maxLines = 1)
            Text(text = subtitle, style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 2)
        }
        AppTextButton(text = removeText, onClick = onRemove)
    }
}

@Composable
private fun subscriptionStatus(report: ReleaseSubscriptionReport): String = stringResource(when (report.status) {
    ReleaseSubscriptionStatus.OK -> Res.string.subscription_status_ok
    ReleaseSubscriptionStatus.NO_MATCHING_APK -> Res.string.subscription_status_no_matching_apk
    ReleaseSubscriptionStatus.ARCHIVED -> Res.string.subscription_status_archived
    ReleaseSubscriptionStatus.NOT_FOUND -> Res.string.subscription_status_not_found
    ReleaseSubscriptionStatus.RATE_LIMITED -> Res.string.subscription_status_rate_limited
    ReleaseSubscriptionStatus.FAILED -> Res.string.subscription_status_failed
})

/** 详情页菜单使用的收藏条目；仓库型来源保留地址，便于回到同一仓库。 */
internal fun MarketAppInfo.toFavorite(addedAt: Long): FavoriteApp = FavoriteApp(
    appId = appId, packageName = packageName, displayName = displayName, icon = icon, source = source,
    openLink = openLink.takeIf { source == AppSource.GITHUB || source == AppSource.GITLAB || source == AppSource.FDROID_CUSTOM }.orEmpty(),
    addedAt = addedAt,
)
