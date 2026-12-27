package com.app.market.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.AppSubCategory
import com.app.market.domain.model.market.GameSubCategory
import com.app.market.domain.model.market.GithubApkAvailability
import com.app.market.domain.model.market.GithubApkStatus
import com.app.market.domain.model.market.GithubRankingEntry
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.repository.AppCategorySources
import com.app.market.domain.repository.GameCategorySources
import com.app.market.resources.*
import com.app.market.ui.component.AppCard
import com.app.market.ui.component.AppCompactButton
import com.app.market.ui.component.AppIcon
import com.app.market.ui.component.AppRow
import com.app.market.ui.component.AppTabRow
import com.app.market.ui.component.AppTextButton
import com.app.market.ui.component.CardSegmentContainer
import com.app.market.ui.component.EmptyState
import com.app.market.ui.component.LoadingBox
import com.app.market.ui.component.LocalPageBackdrop
import com.app.market.ui.component.MainTabScaffold
import com.app.market.ui.component.PageVerticalPadding
import com.app.market.ui.component.ScrollToTopOnChange
import com.app.market.ui.component.SourcePickerDialog
import com.app.market.ui.component.isOs4GlassActive
import com.app.market.ui.component.liquidGlassPanel
import com.app.market.ui.model.AppActionKind
import com.app.market.ui.util.appSourceLabel
import com.app.market.ui.util.installActionText
import com.app.market.viewmodel.CategoryViewModel
import com.app.market.viewmodel.runCatchingCancellable
import kotlinx.coroutines.flow.distinctUntilChanged
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Replace
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun CategoryTab(
    viewModel: CategoryViewModel,
    bottomPadding: Dp,
    onOpenDetail: (MarketAppInfo) -> Unit,
    onOpenRankedRepository: (GithubRankingEntry) -> Unit,
) {
    var category by rememberSaveable { mutableStateOf(AppCategory.GAMES) }
    var picker by remember { mutableStateOf(false) }
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val states by viewModel.states.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val state = states[category] ?: com.app.market.viewmodel.CategoryUiState()
    val listState = rememberLazyListState()

    LaunchedEffect(category, selection) { viewModel.ensureLoaded(category) }
    ScrollToTopOnChange(
        listState = listState,
        category,
        state.source,
        selection.gameSubCategory,
        selection.appSubCategory,
        state.selectedOptionId,
        state.recentlyUpdated,
        state.minStars,
        isBusy = { state.loading },
        observedList = { state.items.size + state.ranking.size },
    )
    LaunchedEffect(listState, category) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= 0 && info.totalItemsCount > 0 && last >= info.totalItemsCount - 3
        }.distinctUntilChanged().collect { if (it) viewModel.loadMore(category) }
    }

    val installText = installActionText()
    val updateText = stringResource(Res.string.update)
    val openText = stringResource(Res.string.open)
    val reserveText = stringResource(Res.string.reserve)
    val gamesLabel = stringResource(Res.string.nav_games)
    val appsLabel = stringResource(Res.string.nav_apps)
    val primaryTabs = remember(gamesLabel, appsLabel) { listOf(gamesLabel, appsLabel) }

    MainTabScaffold(
        title = stringResource(Res.string.nav_categories),
        actions = {
            if (state.source == AppSource.GITHUB) {
                IconButton(
                    onClick = { viewModel.refresh(category) },
                    enabled = !state.loading && !state.loadingMore,
                ) {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.Refresh),
                        contentDescription = stringResource(Res.string.github_ranking_refresh),
                    )
                }
            }
            if (state.source != null) {
                IconButton(onClick = { picker = true }) {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.Replace),
                        contentDescription = stringResource(Res.string.category_source),
                    )
                }
            }
        },
    ) { topPadding, backdrop, scroll ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .then(backdrop)
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scroll.nestedScrollConnection),
            // 严禁在 LazyColumn 上设 spacedBy，以免撕裂 CardSegmentContainer 分段卡片的连续圆角。
            contentPadding = PaddingValues(
                top = topPadding + PageVerticalPadding,
                bottom = bottomPadding + PageVerticalPadding,
            ),
        ) {
            item(key = "category-header") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AppTabRow(
                            tabs = primaryTabs,
                            selectedTabIndex = if (category == AppCategory.GAMES) 0 else 1,
                            onTabSelected = { index ->
                                category = if (index == 0) AppCategory.GAMES else AppCategory.APPS
                            },
                            modifier = Modifier.weight(1f),
                            height = 40.dp,
                        )
                        if (state.source != null) {
                            SourceBadgeChip(
                                label = appSourceLabel(state.source),
                                onClick = { picker = true },
                            )
                        }
                    }

                    if (state.source == AppSource.XIAOMI) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (category == AppCategory.GAMES) {
                                items(GameSubCategory.entries, key = { it.name }) { sub ->
                                    CategoryChip(
                                        text = stringResource(gameSubCategoryRes(sub)),
                                        selected = selection.gameSubCategory == sub,
                                        onClick = { viewModel.selectGameSubCategory(sub) },
                                    )
                                }
                            } else {
                                items(AppSubCategory.entries, key = { it.name }) { sub ->
                                    CategoryChip(
                                        text = stringResource(appSubCategoryRes(sub)),
                                        selected = selection.appSubCategory == sub,
                                        onClick = { viewModel.selectAppSubCategory(sub) },
                                    )
                                }
                            }
                        }
                    }

                    if (state.source != AppSource.XIAOMI && state.options.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(state.options, key = { it.id }) { option ->
                                val label = when (state.source) {
                                    AppSource.TAPTAP -> when (option.id) {
                                        "hot" -> stringResource(Res.string.category_ranking_hot)
                                        "new" -> stringResource(Res.string.category_ranking_new)
                                        "sell" -> stringResource(Res.string.category_ranking_sell)
                                        else -> option.name
                                    }
                                    AppSource.GOOGLE -> when (option.id) {
                                        "overview" -> stringResource(Res.string.google_play_overview)
                                        "chart:free" -> stringResource(Res.string.google_play_chart_free)
                                        "chart:paid" -> stringResource(Res.string.google_play_chart_paid)
                                        "chart:grossing" -> stringResource(Res.string.google_play_chart_grossing)
                                        else -> option.name
                                    }
                                    else -> option.name
                                }
                                CategoryChip(
                                    text = label,
                                    selected = state.selectedOptionId == option.id,
                                    onClick = { viewModel.selectOption(category, option.id) },
                                )
                            }
                        }
                    }

                    if (state.source == AppSource.GITHUB) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            item("sort-popular") {
                                CategoryChip(
                                    text = stringResource(Res.string.github_ranking_popular),
                                    selected = !state.recentlyUpdated,
                                    onClick = { viewModel.sortGithubRanking(category, false, state.minStars) },
                                )
                            }
                            item("sort-recent") {
                                CategoryChip(
                                    text = stringResource(Res.string.github_ranking_recent),
                                    selected = state.recentlyUpdated,
                                    onClick = { viewModel.sortGithubRanking(category, true, state.minStars) },
                                )
                            }
                            item("filter-divider") {
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(18.dp)
                                        .background(MiuixTheme.colorScheme.dividerLine),
                                )
                            }
                            items(listOf(0L, 1_000L, 10_000L), key = { "stars-$it" }) { threshold ->
                                val label = if (threshold == 0L) {
                                    stringResource(Res.string.github_ranking_stars_all)
                                } else {
                                    stringResource(Res.string.github_ranking_stars_at_least, threshold / 1000)
                                }
                                CategoryChip(
                                    text = label,
                                    selected = state.minStars == threshold,
                                    onClick = { viewModel.sortGithubRanking(category, state.recentlyUpdated, threshold) },
                                )
                            }
                        }
                        Text(
                            text = stringResource(Res.string.github_ranking_summary),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            style = MiuixTheme.textStyles.footnote1,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                }
            }

            if ((state.loading || state.source == null) && state.isEmpty) {
                item(key = "loading") { LoadingBox(Modifier.fillMaxWidth().padding(vertical = 80.dp)) }
            }
            if (state.failed) {
                item(key = "error") {
                    AppCard(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        insideMargin = PaddingValues(24.dp),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = if (state.rankingRateLimited) {
                                    stringResource(Res.string.github_ranking_rate_limited)
                                } else {
                                    state.errorMessage.ifBlank { stringResource(Res.string.category_load_failed) }
                                },
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            AppTextButton(text = stringResource(Res.string.retry), onClick = { viewModel.retry(category) })
                        }
                    }
                }
            }
            if (state.source != null && !state.loading && state.isEmpty && !state.failed) {
                item(key = "empty") {
                    EmptyState(
                        text = stringResource(Res.string.no_results),
                        icon = MiuixIcons.Symbol.Search,
                        modifier = Modifier.padding(vertical = 64.dp),
                    )
                }
            }

            itemsIndexed(state.items, key = { _, item -> item.app.packageName }) { index, item ->
                CardSegmentContainer(isFirst = index == 0, isLast = index == state.items.lastIndex) {
                    AppRow(
                        app = item.app,
                        actionText = when (item.actionKind) {
                            AppActionKind.INSTALL -> installText
                            AppActionKind.UPDATE -> updateText
                            AppActionKind.OPEN -> openText
                            AppActionKind.RESERVE -> reserveText
                        },
                        actionKind = item.actionKind,
                        downloadState = downloadStates[item.app.packageName],
                        onOpenDetail = { onOpenDetail(item.app) },
                        onAction = { viewModel.onAction(item) },
                        onInstallDownloaded = viewModel::installDownloaded,
                        onCancel = viewModel::cancelDownload,
                        grouped = true,
                    )
                }
            }
            itemsIndexed(state.ranking, key = { _, entry -> entry.repository }) { index, entry ->
                CardSegmentContainer(isFirst = index == 0, isLast = index == state.ranking.lastIndex) {
                    GithubRankingRow(
                        rank = index + 1,
                        entry = entry,
                        check = viewModel::githubApkStatus,
                        onOpen = { onOpenRankedRepository(entry) },
                    )
                }
            }
            if (state.loadingMore) {
                item(key = "loading-more") { LoadingBox(Modifier.fillMaxWidth().padding(vertical = 16.dp)) }
            }
        }
    }
    SourcePickerDialog(
        show = picker,
        title = stringResource(Res.string.category_source),
        options = if (category == AppCategory.APPS) AppCategorySources else GameCategorySources,
        selected = state.source,
        onSelect = { viewModel.selectSource(category, it) },
        onDismiss = { picker = false },
    )
}

@Composable
private fun SourceBadgeChip(
    label: String,
    onClick: () -> Unit,
) {
    val os4Glass = isOs4GlassActive() && LocalPageBackdrop.current != null
    val chipModifier = if (os4Glass) {
        Modifier.liquidGlassPanel(cornerRadius = 18.dp, withShadow = false)
    } else {
        Modifier.squircleSurface(color = MiuixTheme.colorScheme.surfaceContainer, cornerRadius = 18.dp)
    }
    Row(
        modifier = Modifier
            .height(40.dp)
            .then(chipModifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.Replace, defaultSize = 15.dp),
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = MiuixTheme.colorScheme.primary,
        )
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CategoryChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val os4Glass = isOs4GlassActive() && LocalPageBackdrop.current != null
    val primary = MiuixTheme.colorScheme.primary
    val chipModifier = when {
        selected && os4Glass -> Modifier
            .liquidGlassPanel(cornerRadius = 16.dp, withShadow = false)
            .squircleSurface(color = primary.copy(alpha = 0.20f), cornerRadius = 16.dp)
        selected -> Modifier.squircleSurface(color = primary.copy(alpha = 0.16f), cornerRadius = 16.dp)
        os4Glass -> Modifier.liquidGlassPanel(cornerRadius = 16.dp, withShadow = false)
        else -> Modifier.squircleSurface(color = MiuixTheme.colorScheme.surfaceContainer, cornerRadius = 16.dp)
    }
    Box(
        modifier = Modifier
            .height(32.dp)
            .then(chipModifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.body2,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) primary else MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun GithubRankingRow(
    rank: Int,
    entry: GithubRankingEntry,
    check: suspend (GithubRankingEntry) -> GithubApkStatus,
    onOpen: () -> Unit,
) {
    var status by remember(entry.repository) { mutableStateOf<GithubApkStatus?>(null) }
    LaunchedEffect(entry.repository) { status = runCatchingCancellable { check(entry) }.getOrNull() }
    val uriHandler = LocalUriHandler.current
    val rankColor = when (rank) {
        1 -> Color(0xFFD97706)
        2 -> Color(0xFF64748B)
        3 -> Color(0xFFB45309)
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = rank.toString(),
            style = MiuixTheme.textStyles.headline1,
            fontWeight = FontWeight.Bold,
            color = rankColor,
            modifier = Modifier.width(24.dp),
        )
        if (entry.iconUrl.isNotEmpty()) AppIcon(entry.iconUrl, null, 44.dp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.name,
                style = MiuixTheme.textStyles.headline1,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${entry.repository} · ${stringResource(Res.string.github_ranking_stars, entry.stars.toString())}",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val availability = when {
                status?.rateLimited == true -> Res.string.github_apk_rate_limited
                status?.availability == GithubApkAvailability.AVAILABLE -> Res.string.github_apk_available
                status?.availability == GithubApkAvailability.UNAVAILABLE -> Res.string.github_apk_unavailable
                else -> Res.string.github_apk_unknown
            }
            val meta = listOfNotNull(stringResource(availability), status?.publishedDate?.takeIf(String::isNotBlank)).joinToString(" · ")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .squircleBackground(
                            color = if (status?.availability == GithubApkAvailability.AVAILABLE) {
                                MiuixTheme.colorScheme.primary.copy(alpha = 0.12f)
                            } else {
                                MiuixTheme.colorScheme.surfaceContainerHigh
                            },
                            cornerRadius = 6.dp,
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = meta,
                        style = MiuixTheme.textStyles.footnote1,
                        color = if (status?.availability == GithubApkAvailability.AVAILABLE) {
                            MiuixTheme.colorScheme.primary
                        } else {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        AppCompactButton(
            text = stringResource(Res.string.github_open_page),
            onClick = { uriHandler.openUri(entry.repoUrl) },
        )
    }
}

private fun gameSubCategoryRes(value: GameSubCategory): StringResource = when (value) {
    GameSubCategory.ALL -> Res.string.game_category_all
    GameSubCategory.STRATEGY -> Res.string.game_category_strategy
    GameSubCategory.ACTION -> Res.string.game_category_action
    GameSubCategory.RACING -> Res.string.game_category_racing
    GameSubCategory.RPG -> Res.string.game_category_rpg
    GameSubCategory.CARD -> Res.string.game_category_card
    GameSubCategory.FIGHTING -> Res.string.game_category_fighting
    GameSubCategory.KIDS -> Res.string.game_category_kids
    GameSubCategory.CASUAL -> Res.string.game_category_casual
    GameSubCategory.FLIGHT -> Res.string.game_category_flight
    GameSubCategory.RUNNER -> Res.string.game_category_runner
}

private fun appSubCategoryRes(value: AppSubCategory): StringResource = when (value) {
    AppSubCategory.TOOLS -> Res.string.category_tools
    AppSubCategory.MEDIA -> Res.string.category_media
    AppSubCategory.SOCIAL -> Res.string.category_social
    AppSubCategory.OFFICE -> Res.string.category_office
    AppSubCategory.EDUCATION -> Res.string.category_education
    AppSubCategory.SHOPPING -> Res.string.category_shopping
    AppSubCategory.SPORTS -> Res.string.category_sports
}
