package com.app.market.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.app.market.domain.model.download.DownloadState
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.isDownloadBlocked
import com.app.market.platform.UiPlatform
import com.app.market.resources.Res
import com.app.market.resources.apkpure_open_website
import com.app.market.resources.back
import com.app.market.resources.open_link_failed
import com.app.market.ui.component.AppTextButton
import io.ktor.http.encodeURLParameter
import org.koin.compose.koinInject
import com.app.market.resources.cancel
import com.app.market.resources.clear_history
import com.app.market.resources.clear_search
import com.app.market.resources.nav_search
import com.app.market.resources.no_results
import com.app.market.resources.open
import com.app.market.resources.reserve
import com.app.market.resources.search_hint
import com.app.market.resources.search_lsposed_hint
import com.app.market.resources.search_more
import com.app.market.resources.search_more_retry
import com.app.market.resources.search_repository_hint
import com.app.market.resources.search_history
import com.app.market.resources.search_candidate_download_unavailable
import com.app.market.ui.component.updateSignatureLabel
import com.app.market.resources.search_candidate_size_unknown
import com.app.market.resources.search_candidate_version_unknown
import com.app.market.resources.search_compare_sources
import com.app.market.resources.search_collapse_sources
import com.app.market.resources.source_version_build
import com.app.market.resources.switch_search_source
import com.app.market.resources.update
import com.app.market.ui.component.AdaptiveTopAppBar
import com.app.market.ui.component.AppRow
import com.app.market.ui.component.CardSegmentContainer
import com.app.market.ui.component.LocalMainTabNavigation
import com.app.market.ui.component.LocalOverlayBackdrop
import com.app.market.ui.component.LocalPageBackdrop
import com.app.market.ui.component.LoadingBox
import com.app.market.ui.component.PageVerticalPadding
import com.app.market.ui.component.ScrollToTopOnChange
import com.app.market.ui.component.SearchSourcesDialog
import com.app.market.ui.component.blur.BlurredBar
import com.app.market.ui.component.blur.rememberBlurBackdrop
import com.app.market.ui.component.isOs4GlassActive
import com.app.market.ui.component.liquidGlassPanel
import com.app.market.ui.theme.LocalEnableOs4Glass
import com.app.market.ui.model.AppActionKind
import com.app.market.ui.util.appSourceLabel
import com.app.market.ui.util.formatSize
import com.app.market.ui.util.installActionText
import com.app.market.ui.util.rememberIsWideScreen
import com.app.market.viewmodel.SearchUiState
import com.app.market.viewmodel.SearchViewModel
import com.app.market.viewmodel.searchCandidateId
import kotlinx.coroutines.flow.distinctUntilChanged
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Replace
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import kotlin.math.roundToInt

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SearchTab(
    viewModel: SearchViewModel,
    bottomPadding: Dp,
    onOpenDetail: (MarketAppInfo) -> Unit,
    isCurrentPage: Boolean = true,
    focusRequestId: Int = 0,
    onBack: (() -> Unit)? = null,
    focusOnEnter: Boolean = false,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val downloadStates = viewModel.downloadStates.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    // Infinite scroll: fire on entering the bottom zone; distinctUntilChanged stops a stale "at bottom"
    // from re-firing after a new search.
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible >= 0 && info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 3
        }
            .distinctUntilChanged()
            .collect { atBottom -> if (atBottom) viewModel.loadMore() }
    }
    // 切换搜索结果或重试时无闪烁钉顶直至列表稳定，避免 key 恢复造成跳闪。
    val currentSearchState by rememberUpdatedState(state)
    ScrollToTopOnChange(
        listState = listState,
        state.searchEpoch,
        isBusy = { currentSearchState.loading },
        observedList = { currentSearchState.results },
    )

    val scrollBehavior = MiuixScrollBehavior()
    val isWideScreen = rememberIsWideScreen()
    // 大标题折叠时把搜索框上方 12dp 收到 0；宽屏顶栏不折叠，恒为 0
    val collapsingTopPadding = Modifier.collapsingTopPadding(
        max = if (isWideScreen) 0.dp else 12.dp,
        fraction = { scrollBehavior.state.collapsedFraction },
    )
    var searchExpanded by remember { mutableStateOf(false) }
    var showSourcePicker by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var handledFocusRequestId by remember { mutableIntStateOf(focusRequestId) }

    LaunchedEffect(focusRequestId) {
        if (isCurrentPage && focusRequestId != handledFocusRequestId) {
            handledFocusRequestId = focusRequestId
            searchExpanded = true
            // Let InputField apply its expanded state before requesting focus. This is required by
            // its Android 8 focus workaround, which temporarily disables the collapsed text field.
            withFrameNanos { }
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    LaunchedEffect(focusOnEnter) {
        if (focusOnEnter && state.keyword.isEmpty()) {
            searchExpanded = true
            withFrameNanos { }
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    // A search is "active" when the field is actually focused or a keyword is present (e.g. searched
    // via a history chip, which does not focus the field). Using the real focus state (not the
    // sticky `searchExpanded`, which only flips true on focus gain) keeps the cancel button and the
    // Back gating from sticking after focus is lost.
    val searchActive = isFocused || state.keyword.isNotEmpty()
    val dismissSearchInput: () -> Unit = {
        focusManager.clearFocus()
        keyboardController?.hide()
    }
    val cancelSearch: () -> Unit = {
        viewModel.clearSearch()
        searchExpanded = false
        dismissSearchInput()
    }

    // While a search is active, Back clears it first (taking priority over the pager's
    // back-to-home handler); only once there is no active search does Back fall through.
    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = backState,
        isBackEnabled = isCurrentPage && searchActive,
        onBackCompleted = cancelSearch,
    )

    val backdrop = rememberBlurBackdrop()
    val blurActive = backdrop != null
    val os4Glass = LocalEnableOs4Glass.current && blurActive && isRuntimeShaderSupported()
    val barColor = if (blurActive) Color.Transparent else MiuixTheme.colorScheme.surface

    Scaffold(
        containerColor = if (os4Glass) Color.Transparent else MiuixTheme.colorScheme.surface,
        topBar = {
            val topBarContent: @Composable () -> Unit = {
                AdaptiveTopAppBar(
                    title = stringResource(Res.string.nav_search),
                    color = barColor,
                    backdrop = backdrop,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = if (onBack != null) {
                        {
                            val layoutDirection = LocalLayoutDirection.current
                            IconButton(onClick = {
                                dismissSearchInput()
                                onBack()
                            }) {
                                Icon(
                                    painter = rememberSymbolPainter(MiuixIcons.Symbol.Back),
                                    contentDescription = stringResource(Res.string.back),
                                    tint = MiuixTheme.colorScheme.onSurface,
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
                                    },
                                )
                            }
                        }
                    } else {
                        LocalMainTabNavigation.current
                    },
                    actions = {
                        // 与推荐页保持一致：顶栏用图标按钮打开换源，而不是文字按钮。
                        IconButton(onClick = {
                            dismissSearchInput()
                            showSourcePicker = true
                        }) {
                            Icon(
                                painter = rememberSymbolPainter(MiuixIcons.Symbol.Replace),
                                contentDescription = stringResource(Res.string.switch_search_source),
                            )
                        }
                    },
                    bottomContent = {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                InputField(
                                    query = state.keyword,
                                    onQueryChange = viewModel::setKeyword,
                                    onSearch = {
                                        viewModel.runSearch()
                                        dismissSearchInput()
                                    },
                                    expanded = searchExpanded,
                                    onExpandedChange = { searchExpanded = it },
                                    label = stringResource(
                                        when {
                                            state.sources.all { it == AppSource.GITHUB || it == AppSource.GITLAB } ->
                                                Res.string.search_repository_hint
                                            state.sources.singleOrNull() == AppSource.LSPOSED ->
                                                Res.string.search_lsposed_hint
                                            else -> Res.string.search_hint
                                        },
                                    ),
                                    interactionSource = interactionSource,
                                    modifier = Modifier
                                        .focusRequester(focusRequester)
                                        .weight(1f)
                                        .padding(horizontal = 12.dp)
                                        .padding(bottom = 6.dp).then(collapsingTopPadding),
                                )
                                AnimatedVisibility(
                                    visible = searchActive,
                                    enter = expandHorizontally() + fadeIn(),
                                    exit = shrinkHorizontally() + fadeOut(),
                                ) {
                                    Text(
                                        text = stringResource(Res.string.cancel),
                                        fontWeight = FontWeight.Bold,
                                        color = MiuixTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .padding(start = 4.dp, end = 16.dp)
                                            .padding(bottom = 6.dp).then(collapsingTopPadding)
                                            .clickable(interactionSource = null, indication = null, onClick = cancelSearch),
                                    )
                                }
                            }
                            SourceShortcutRow(
                                selected = state.sources,
                                onSelect = viewModel::setSearchSource,
                                modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 6.dp),
                            )
                        }
                    },
                )
            }
            if (os4Glass) {
                topBarContent()
            } else {
                BlurredBar(backdrop = backdrop, blurActive = blurActive, content = topBarContent)
            }
        },
    ) { innerPadding ->
        val backdropModifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier
        val layoutDirection = LocalLayoutDirection.current
        val contentPadding = PaddingValues(
            start = innerPadding.calculateStartPadding(layoutDirection) + 12.dp,
            end = innerPadding.calculateEndPadding(layoutDirection) + 12.dp,
            top = innerPadding.calculateTopPadding() + PageVerticalPadding,
            bottom = (if (onBack != null) innerPadding.calculateBottomPadding() else bottomPadding) + PageVerticalPadding,
        )
        CompositionLocalProvider(LocalOverlayBackdrop provides (backdrop ?: LocalPageBackdrop.current)) {
            Box(Modifier.fillMaxHeight()) {
                Crossfade(
                    targetState = state.loading && state.results.isEmpty(),
                    modifier = Modifier
                        .fillMaxSize()
                        .then(backdropModifier),
                    label = "search",
                ) { fullScreenLoading ->
                    if (fullScreenLoading) {
                        LoadingBox(Modifier.fillMaxSize().padding(contentPadding))
                    } else {
                        SearchResultsList(
                            state = state,
                            listState = listState,
                            downloadStates = downloadStates,
                            contentPadding = contentPadding,
                            scrollBehavior = scrollBehavior,
                            viewModel = viewModel,
                            onSearchHistory = { item ->
                                viewModel.searchWith(item)
                                dismissSearchInput()
                            },
                            onOpenDetail = onOpenDetail,
                        )
                    }
                }
            }
            if (showSourcePicker) {
                SearchSourcesDialog(state.sources, viewModel::setSearchSources, { showSourcePicker = false })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
/** 顶部留白按 [fraction] 从 [max] 收到 0，在布局阶段求值，组合不订阅折叠进度。 */
private fun Modifier.collapsingTopPadding(max: Dp, fraction: () -> Float): Modifier = layout { measurable, constraints ->
    val extra = (max.toPx() * (1f - fraction())).roundToInt().coerceAtLeast(0)
    val placeable = measurable.measure(constraints.offset(vertical = -extra))
    layout(placeable.width, placeable.height + extra) {
        placeable.place(0, extra)
    }
}

@Composable
private fun SearchResultsList(
    state: SearchUiState,
    listState: LazyListState,
    downloadStates: State<Map<String, DownloadState>>,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    viewModel: SearchViewModel,
    onSearchHistory: (String) -> Unit,
    onOpenDetail: (MarketAppInfo) -> Unit,
) {
    val installText = installActionText()
    val updateText = stringResource(Res.string.update)
    val openText = stringResource(Res.string.open)
    val reserveText = stringResource(Res.string.reserve)
    val noResults = stringResource(Res.string.no_results)
    var comparedPackage by remember(state.searchEpoch, state.sources) { mutableStateOf<String?>(null) }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = contentPadding,
    ) {
        // Compact spinner only for a re-search (results present) — a fresh search uses the centered
        // full-screen one; the gate also prevents a stray spinner mid-Crossfade (loading true, no results).
        if (state.loading && state.results.isNotEmpty()) item(key = "loading") { LoadingBox() }
        if (state.errorMessage.isNotEmpty()) {
            item(key = "error") {
                Column(modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text(state.errorMessage, color = MiuixTheme.colorScheme.onErrorContainer)
                    val keyword = state.activeKeyword.ifBlank { state.keyword }.trim()
                    if (state.sources.singleOrNull() == AppSource.APKPURE && keyword.isNotEmpty()) {
                        val uriHandler = LocalUriHandler.current
                        val uiPlatform = koinInject<UiPlatform>()
                        val errorText = stringResource(Res.string.open_link_failed)
                        AppTextButton(text = stringResource(Res.string.apkpure_open_website), onClick = {
                            val query = keyword.encodeURLParameter()
                            runCatching { uriHandler.openUri("https://apkpure.com/search?q=$query") }
                                .onFailure { uiPlatform.showToast(errorText) }
                        })
                    }
                }
            }
        } else if (state.showNoResults) {
            item(key = "empty") {
                Text(
                    noResults,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        if (state.results.isEmpty() && state.keyword.isBlank() && state.history.isNotEmpty()) {
            item(key = "history") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(Res.string.search_history),
                            style = MiuixTheme.textStyles.title4,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(Res.string.clear_history),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.clickable(
                                interactionSource = null,
                                indication = null,
                                onClick = viewModel::clearHistory,
                            ),
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.history.forEach { item ->
                            val selected = state.selectedHistory == item
                            val os4Glass = isOs4GlassActive() && LocalPageBackdrop.current != null
                            Box(
                                modifier = Modifier
                                    .then(
                                        if (os4Glass) {
                                            Modifier.liquidGlassPanel(cornerRadius = 14.dp, withShadow = false)
                                        } else {
                                            Modifier.squircleSurface(
                                                color = MiuixTheme.colorScheme.surfaceContainer,
                                                cornerRadius = 14.dp,
                                            )
                                        },
                                    )
                                    .combinedClickable(
                                        onClick = { onSearchHistory(item) },
                                        onLongClick = { viewModel.selectHistory(item) },
                                    ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(item, style = MiuixTheme.textStyles.body1)
                                    AnimatedVisibility(
                                        visible = selected,
                                        enter = expandHorizontally(expandFrom = Alignment.Start) + fadeIn(),
                                        exit = shrinkHorizontally(shrinkTowards = Alignment.Start) + fadeOut(),
                                    ) {
                                        Icon(
                                            painter = rememberSymbolPainter(MiuixIcons.Symbol.Close1),
                                            contentDescription = stringResource(Res.string.clear_search),
                                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            modifier = Modifier
                                                .clickable(
                                                    interactionSource = null,
                                                    indication = null,
                                                    onClick = { viewModel.removeHistory(item) },
                                                )
                                                .padding(start = 8.dp)
                                                .size(13.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        for (group in state.results) {
            val packageName = group.app.packageName
            val expanded = comparedPackage == packageName && group.candidates.size > 1
            item(key = packageName) {
                val activity by remember(packageName) {
                    derivedStateOf { downloadStates.value[packageName] }
                }
                val task = activity
                val currentTaskCandidate = task?.let { download ->
                    group.candidates.firstOrNull { candidate ->
                        (download.source == null || download.source == candidate.app.source) &&
                            (candidate.app.source != AppSource.FDROID_CUSTOM || download.appId == candidate.app.appId) &&
                            (download.versionCode == 0L || download.versionCode == candidate.app.versionCode)
                    }
                }
                val item = currentTaskCandidate ?: group.primary
                val app = item.app
                val row: @Composable (Boolean) -> Unit = { grouped ->
                    AppRow(
                        app = app,
                        modifier = if (grouped) Modifier else Modifier.animateItem(placementSpec = null),
                        actionText = when (item.actionKind) {
                            AppActionKind.INSTALL -> installText
                            AppActionKind.UPDATE -> updateText
                            AppActionKind.OPEN -> openText
                            AppActionKind.RESERVE -> reserveText
                        },
                        actionKind = item.actionKind,
                        downloadState = task.takeIf { currentTaskCandidate != null },
                        onOpenDetail = { onOpenDetail(app) },
                        onAction = { viewModel.onAction(item) },
                        onResumeDownload = { viewModel.download(app, item.actionKind == AppActionKind.UPDATE) },
                        onInstallDownloaded = viewModel::installDownloaded,
                        onCancel = viewModel::cancelDownload,
                        showSearchTags = true,
                        showSourceTag = state.sources.size > 1,
                        grouped = grouped,
                    )
                }
                if (group.candidates.size > 1) {
                    CardSegmentContainer(true, true, Modifier.animateItem(placementSpec = null), horizontalPadding = 0.dp) {
                        row(true)
                        AppTextButton(
                            text = if (expanded) stringResource(Res.string.search_collapse_sources)
                            else stringResource(Res.string.search_compare_sources, group.candidates.size),
                            onClick = { comparedPackage = if (expanded) null else packageName },
                            modifier = Modifier.padding(start = 13.dp, bottom = 8.dp),
                        )
                    }
                } else {
                    row(false)
                }
            }
            if (expanded) {
                items(group.candidates, key = { "search-candidate:$packageName:${it.app.searchCandidateId()}" }) { candidate ->
                    SearchSourceComparisonRow(candidate.app, candidate.actionKind) { onOpenDetail(candidate.app) }
                }
            }
        }

        if (state.loadingMore) {
            item(key = "loadmore") { LoadingBox() }
        } else if (!state.loading && state.hasMore && state.activeKeyword.isNotBlank()) {
            item(key = "loadmore-action") {
                Text(
                    text = stringResource(if (state.paginationFailed) Res.string.search_more_retry else Res.string.search_more),
                    modifier = Modifier.clickable { viewModel.loadMore(retry = true) }.padding(12.dp),
                    color = MiuixTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun SearchSourceComparisonRow(app: MarketAppInfo, actionKind: AppActionKind, onOpen: () -> Unit) {
    val version = when {
        app.versionCode > 0L -> stringResource(Res.string.source_version_build, app.versionName.ifBlank { "—" }, app.versionCode)
        app.versionName.isNotBlank() -> app.versionName
        else -> stringResource(Res.string.search_candidate_version_unknown)
    }
    val size = formatSize(app.apkSize).ifBlank { stringResource(Res.string.search_candidate_size_unknown) }
    val status = when {
        app.isDownloadBlocked() -> stringResource(Res.string.search_candidate_download_unavailable)
        actionKind == AppActionKind.RESERVE -> stringResource(Res.string.reserve)
        actionKind == AppActionKind.UPDATE -> updateSignatureLabel(app.updateSignature)
        else -> null
    }
    CardSegmentContainer(isFirst = true, isLast = true, modifier = Modifier.padding(start = 16.dp), horizontalPadding = 0.dp) {
        ArrowPreference(
            title = if (app.source == AppSource.FDROID_CUSTOM) app.openLink else appSourceLabel(app.source),
            summary = if (status == null) "$version · $size" else "$version · $size\n$status",
            onClick = onOpen,
        )
    }
}

/** 优先显示当前搜索来源，点击胶囊可以快速切到单源。 */
@Composable
private fun SourceShortcutRow(
    selected: Set<AppSource>,
    onSelect: (AppSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ordered = remember(selected) {
        AppSource.entries.filterNot { it == AppSource.FDROID_TUNA }.sortedBy { it !in selected }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(selected) { listState.scrollToItem(0) }
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 4.dp),
    ) {
        items(ordered, key = { it.token }) { source ->
            val isSelected = source in selected
            val os4Glass = isOs4GlassActive() && LocalPageBackdrop.current != null
            Box(
                modifier = Modifier
                    .then(
                        when {
                            isSelected -> Modifier.squircleSurface(
                                color = MiuixTheme.colorScheme.primary,
                                cornerRadius = 14.dp,
                            )
                            os4Glass -> Modifier.liquidGlassPanel(cornerRadius = 14.dp, withShadow = false)
                            else -> Modifier.squircleSurface(
                                color = MiuixTheme.colorScheme.surfaceContainer,
                                cornerRadius = 14.dp,
                            )
                        },
                    )
                    .clickable(interactionSource = null, indication = null) {
                        if (!isSelected || selected.size > 1) onSelect(source)
                    },
            ) {
                Text(
                    text = appSourceLabel(source),
                    style = MiuixTheme.textStyles.body2,
                    color = if (isSelected) {
                        MiuixTheme.colorScheme.onPrimary
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

