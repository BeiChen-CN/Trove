package com.app.market.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.app.market.domain.model.download.DownloadPhase
import com.app.market.domain.repository.DownloadRepository
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.preference.HomePage
import com.app.market.domain.repository.MainTabId
import com.app.market.domain.repository.FeaturePreferencesRepository
import com.app.market.domain.repository.UpdatePreferencesRepository
import com.app.market.domain.repository.ThemePreferencesRepository
import com.app.market.platform.UiPlatform
import com.app.market.resources.Res
import com.app.market.resources.nav_search
import com.app.market.resources.nav_mine
import com.app.market.resources.nav_updates
import com.app.market.resources.nav_categories
import com.app.market.resources.nav_explore
import com.app.market.resources.nav_downloads
import com.app.market.ui.screen.DownloadingAppsTab
import com.app.market.viewmodel.DownloadingAppsViewModel
import com.app.market.ui.screen.CategoryTab
import com.app.market.ui.screen.DiscoveryTab
import com.app.market.viewmodel.CategoryViewModel
import com.app.market.viewmodel.DiscoveryViewModel
import org.koin.compose.viewmodel.koinViewModel
import com.app.market.ui.component.FloatingBottomBar
import com.app.market.ui.component.FloatingBottomBarItem
import com.app.market.ui.component.LocalMainTabNavigation
import com.app.market.ui.component.LocalPageBackdrop
import com.app.market.ui.component.isOs4GlassActive
import com.app.market.ui.component.rememberHapticDebouncer
import com.app.market.ui.component.blur.BlurredBar
import com.app.market.ui.component.blur.rememberBlurBackdrop
import com.app.market.ui.component.blur.rememberOs4CompositedBackdrop
import com.app.market.ui.screen.SearchTab
import com.app.market.ui.screen.SettingsTab
import com.app.market.ui.screen.UpdatesTab
import com.app.market.ui.theme.LocalEnableFloatingBottomBar
import com.app.market.ui.theme.LocalEnableFloatingBottomBarBlur
import com.app.market.ui.theme.LocalEnableNavigationBadge
import com.app.market.ui.util.rememberIsWideScreen
import com.app.market.viewmodel.InstallerSettingsViewModel
import com.app.market.viewmodel.SearchViewModel
import com.app.market.viewmodel.UpdatesViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.BadgedBox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.NavigationRail
import top.yukonga.miuix.kmp.basic.NavigationRailItem
import top.yukonga.miuix.kmp.basic.NavigationRailValue
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberNavigationRailState
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationRail
import top.yukonga.miuix.kmp.glass.GlassNavigationRailDefaults
import top.yukonga.miuix.kmp.glass.rememberGlassNavigationRailState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Compass
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.Profile
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Update
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PagerGestureNestedScrollConnection
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.pagerGestureOverride
import top.yukonga.miuix.kmp.utils.springAnimateToPage

// 主页签集合按平台能力裁剪：桌面端（无法扫描已装应用 / 安装）不含「更新」。
// 用户的隐藏开关落在 [MainTabId]，UI 枚举只做能力映射。
private enum class MainTab(val id: MainTabId) {
    Recommendations(MainTabId.RECOMMENDATIONS),
    Category(MainTabId.CATEGORY),
    Updates(MainTabId.UPDATES),
    Search(MainTabId.SEARCH),
    Settings(MainTabId.SETTINGS),
    Downloads(MainTabId.DOWNLOADS),
}

@Composable
fun MainPage(
    navigator: Navigator,
    updatesViewModel: UpdatesViewModel,
    searchViewModel: SearchViewModel,
    installerSettingsViewModel: InstallerSettingsViewModel,
    pendingSearchKeyword: String? = null,
    onPendingSearchConsumed: () -> Unit = {},
) {
    val updatePreferences = koinInject<UpdatePreferencesRepository>()
    val featurePreferences = koinInject<FeaturePreferencesRepository>()
    val updatePrefsReady by updatePreferences.initialized.collectAsStateWithLifecycle()
    val featurePrefsReady by featurePreferences.initialized.collectAsStateWithLifecycle()
    // 初始化页码与可见标签必须使用已持久化的值，否则冷启动可能停在默认推荐页。
    if (!updatePrefsReady || !featurePrefsReady) return

    val uiPlatform = koinInject<UiPlatform>()
    val themePreferences = koinInject<ThemePreferencesRepository>()
    val preferencesInitialized by themePreferences.initialized.collectAsStateWithLifecycle()
    val enableFloatingBottomBar = LocalEnableFloatingBottomBar.current
    val enableFloatingBottomBarBlur = LocalEnableFloatingBottomBarBlur.current
    val updatesState by updatesViewModel.uiState.collectAsStateWithLifecycle()
    val featureSettings by updatesViewModel.featureSettings.collectAsStateWithLifecycle()
    val appManagementSupported = uiPlatform.packageInstallationSupported
    // 桌面端按平台能力裁剪「更新」，设置始终保留在主导航。
    val tabs = remember(appManagementSupported, featureSettings.hiddenMainTabs) {
        buildList {
            add(MainTab.Recommendations)
            add(MainTab.Category)
            if (appManagementSupported) add(MainTab.Updates)
            add(MainTab.Search)
            add(MainTab.Settings)
            add(MainTab.Downloads)
        }.filterNot { it != MainTab.Settings && it.id in featureSettings.hiddenMainTabs }
    }
    val searchPage = tabs.indexOf(MainTab.Search)
    fun homeIndexOf(page: HomePage): Int =
        tabs.indexOf(page.toTab()).takeIf { it >= 0 } ?: 0

    // Initial page reads the seeded value once (no launch jump); reactive for the Back target.
    val homePage by updatesViewModel.homePage.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(
        initialPage = homeIndexOf(updatesViewModel.homePage.value),
        pageCount = { tabs.size },
    )
    val mainPagerState = rememberMainPagerState(pagerState)
    val hapticFeedback = LocalHapticFeedback.current
    val tabHapticDebouncer = rememberHapticDebouncer()
    val selectedPage = mainPagerState.selectedPage.coerceIn(tabs.indices)
    val isWideScreen = rememberIsWideScreen()
    val tasks = koinInject<DownloadRepository>().taskStates.collectAsStateWithLifecycle()
    val downloadBadge by remember(tasks) {
        derivedStateOf {
            var active = 0
            var known = 0
            var total = 0L
            for (task in tasks.value.values) {
                if (task.phase != DownloadPhase.DOWNLOADING && task.phase != DownloadPhase.FINALIZING) continue
                active++
                task.progress?.let { progress ->
                    known++
                    total += progress.coerceIn(0, 100)
                }
            }
            when {
                active == 0 -> null
                known != active -> active.toString()
                else -> "${total / active}%"
            }
        }
    }
    val updateBadge = updatesState.updates.size.takeIf { it > 0 }?.toString()
    val openUpdates = {
        val index = tabs.indexOf(MainTab.Updates)
        if (index >= 0) mainPagerState.animateToPage(index) else navigator.push(Route.AvailableUpdates)
    }
    val shortcuts: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (appManagementSupported && MainTab.Updates !in tabs) {
                MainTabShortcut(MainTab.Updates, navigationBadge(MainTab.Updates, updateBadge, downloadBadge), openUpdates)
            }
            if (MainTab.Downloads !in tabs) {
                MainTabShortcut(MainTab.Downloads, navigationBadge(MainTab.Downloads, updateBadge, downloadBadge)) {
                    navigator.push(Route.DownloadingApps)
                }
            }
        }
    }
    var notificationPermissionRequested by remember { mutableStateOf(false) }
    var searchFocusRequestId by remember { mutableIntStateOf(0) }
    val onSearchTabClick = {
        if (searchPage < 0) {
            if (navigator.current() !is Route.Search) navigator.push(Route.Search)
        } else if (selectedPage == searchPage && !mainPagerState.isNavigating) {
            searchFocusRequestId += 1
        } else {
            mainPagerState.animateToPage(searchPage)
        }
    }
    val onTabClick: (Int, MainTab) -> Unit = { index, tab ->
        if (index != mainPagerState.selectedPage && tabHapticDebouncer.tryAcquire()) {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
        if (tab == MainTab.Search) onSearchTabClick() else mainPagerState.animateToPage(index)
    }
    val startInitialCheckAfterAppListPermission = {
        val launched = uiPlatform.requestInstalledAppsPermission {
            updatesViewModel.startInitialCheck()
        }
        if (!launched) updatesViewModel.startInitialCheck()
    }

    LaunchedEffect(pendingSearchKeyword) {
        val keyword = pendingSearchKeyword ?: return@LaunchedEffect
        if (searchPage >= 0) {
            mainPagerState.animateToPage(searchPage)
            if (keyword.isNotEmpty()) searchViewModel.searchWith(keyword) else searchFocusRequestId += 1
        } else {
            if (keyword.isNotEmpty()) searchViewModel.searchWith(keyword)
            if (navigator.current() !is Route.Search) navigator.push(Route.Search)
        }
        onPendingSearchConsumed()
    }

    // Keep selectedPage (nav-bar highlight + per-tab gating) in sync when the user swipes the pager,
    // not just when a tab is tapped (animateToPage).
    LaunchedEffect(mainPagerState.pagerState.currentPage) {
        mainPagerState.syncPage()
    }

    // Update checking (and its permission dance) only applies where app management is supported.
    LaunchedEffect(Unit) {
        if (appManagementSupported && !notificationPermissionRequested) {
            notificationPermissionRequested = true
            val launched = uiPlatform.requestPostNotificationsPermission {
                startInitialCheckAfterAppListPermission()
            }
            if (!launched) startInitialCheckAfterAppListPermission()
        }
    }

    MainScreenBackHandler(mainPagerState, navigator, homeIndexOf(homePage))

    val openDetail: (MarketAppInfo) -> Unit = { app ->
        navigator.push(Route.AppDetail(
            appId = app.appId,
            packageName = app.packageName,
            displayName = app.displayName,
            externalQuery = app.openLink.takeIf {
                it.isNotBlank() && (app.source == AppSource.APKPURE || app.source == AppSource.GITHUB)
            },
            source = app.source,
        ))
    }

    val pagerContent: @Composable (Modifier, Dp) -> Unit = { pagerModifier, bottomPadding ->
        val pagerFlingBehavior = PagerDefaults.flingBehavior(
            state = mainPagerState.pagerState,
            snapAnimationSpec = PagerNavigationSpringSpec,
        )
        HorizontalPager(
            modifier = pagerModifier.pagerGestureOverride(
                pagerState = mainPagerState.pagerState,
                flingBehavior = pagerFlingBehavior,
            ),
            state = mainPagerState.pagerState,
            userScrollEnabled = false,
            flingBehavior = pagerFlingBehavior,
            pageNestedScrollConnection = PagerGestureNestedScrollConnection,
            overscrollEffect = null,
            // 页数和内容在不同阶段更新，旧内容可能短暂收到新页的索引。
            key = { tabs.getOrNull(it)?.id ?: it },
            verticalAlignment = Alignment.Top,
        ) { page ->
            val tab = tabs.getOrNull(page) ?: return@HorizontalPager
            CompositionLocalProvider(LocalMainTabNavigation provides shortcuts) {
                when (tab) {
                    MainTab.Recommendations -> {
                        val viewModel = koinViewModel<DiscoveryViewModel>()
                        DiscoveryTab(viewModel, bottomPadding, openDetail,
                            updatesViewModel = updatesViewModel.takeIf { appManagementSupported },
                            onViewUpdates = openUpdates,
                            onOpenSearch = onSearchTabClick)
                    }
    
                    MainTab.Category -> {
                        val viewModel = koinViewModel<CategoryViewModel>()
                        CategoryTab(viewModel, bottomPadding, openDetail) { entry ->
                            navigator.push(Route.AppDetail(0L, "", entry.name, entry.repoUrl, AppSource.GITHUB))
                        }
                    }
    
                    MainTab.Updates -> UpdatesTab(
                        viewModel = updatesViewModel,
                        bottomPadding = bottomPadding,
                        onOpenDetail = openDetail,
                    )
    
                    MainTab.Search -> SearchTab(
                        viewModel = searchViewModel,
                        bottomPadding = bottomPadding,
                        onOpenDetail = openDetail,
                        isCurrentPage = selectedPage == page,
                        focusRequestId = searchFocusRequestId,
                    )
    
                    MainTab.Downloads -> {
                        val viewModel = koinViewModel<DownloadingAppsViewModel>()
                        DownloadingAppsTab(viewModel, bottomPadding) { state ->
                            val source = state.source ?: updatesViewModel.searchSources.value.firstOrNull() ?: AppSource.Default.first()
                            navigator.push(Route.AppDetail(state.appId, state.packageName, state.displayName, source = source))
                        }
                    }
    
                    MainTab.Settings -> SettingsTab(updatesViewModel, installerSettingsViewModel, bottomPadding)
                }
            }
        }
    }

    val os4Glass = isOs4GlassActive()
    val pageBackdrop = LocalPageBackdrop.current
    if (isWideScreen) {
        val glassItems = tabs.map { tab ->
            val label = stringResource(tab.labelRes)
            GlassNavigationItem(
                icon = tab.icon,
                label = label,
                contentDescription = label,
                badge = navigationBadge(tab, updateBadge, downloadBadge),
            )
        }
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = if (os4Glass) Color.Transparent else MiuixTheme.colorScheme.surface,
        ) { _ ->
            if (preferencesInitialized && os4Glass && pageBackdrop != null) {
                // GlassNavigationRail 为 fillMaxSize() 覆盖层，须使用 Box 叠放，避免在 Row 中挤压 Pager 至 0 宽（#23）。
                val glassRailState = rememberGlassNavigationRailState(initialExpanded = true)
                val startInsets = WindowInsets.displayCutout.union(WindowInsets.navigationBars)
                    .only(WindowInsetsSides.Start)
                Box(Modifier.fillMaxSize()) {
                    pagerContent(
                        Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(startInsets)
                            .padding(start = GlassNavigationRailDefaults.ExpandedWidth + GlassNavigationRailDefaults.Margin)
                            .consumeWindowInsets(startInsets)
                            .windowInsetsPadding(
                                WindowInsets.systemBars.union(WindowInsets.displayCutout)
                                    .only(WindowInsetsSides.End),
                            ),
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                    )
                    GlassNavigationRail(
                        items = glassItems,
                        selectedIndex = selectedPage,
                        onSelect = { index -> tabs.getOrNull(index)?.let { onTabClick(index, it) } },
                        backdrop = pageBackdrop,
                        state = glassRailState,
                        showToggle = false,
                        modifier = Modifier.align(Alignment.TopStart),
                    )
                }
            } else {
                Row(Modifier.fillMaxSize()) {
                    if (preferencesInitialized) {
                        val railState = rememberNavigationRailState(
                            initialValue = if (themePreferences.navRailExpanded.value) {
                                NavigationRailValue.Expanded
                            } else {
                                NavigationRailValue.Collapsed
                            },
                        )
                        LaunchedEffect(railState.currentValue) {
                            themePreferences.setNavRailExpanded(railState.isExpanded)
                        }
                        NavigationRail(state = railState) {
                            tabs.forEachIndexed { index, tab ->
                                NavigationRailItem(
                                    selected = selectedPage == index,
                                    onClick = { onTabClick(index, tab) },
                                    icon = tab.icon,
                                    label = stringResource(tab.labelRes),
                                    badge = navigationBadge(tab, updateBadge, downloadBadge),
                                )
                            }
                        }
                    }
                    pagerContent(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            // The rail already absorbed the start-side cutout/nav-bar insets; the end
                            // side has no rail, so pad it here (and mark it consumed for descendants).
                            .consumeWindowInsets(
                                WindowInsets.displayCutout.union(WindowInsets.navigationBars)
                                    .only(WindowInsetsSides.Start),
                            )
                            .windowInsetsPadding(
                                WindowInsets.systemBars.union(WindowInsets.displayCutout)
                                    .only(WindowInsetsSides.End),
                            ),
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                    )
                }
            }
        }
    } else {
        val blurBackdrop = rememberBlurBackdrop()
        val blurActive = blurBackdrop != null
        val barColor = if (blurActive) Color.Transparent else MiuixTheme.colorScheme.surface
        val glassBackdrop = rememberOs4CompositedBackdrop()
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = if (os4Glass) Color.Transparent else MiuixTheme.colorScheme.surface,
            bottomBar = {
                if (!enableFloatingBottomBar) {
                    if (os4Glass && (blurBackdrop != null || pageBackdrop != null)) {
                        val glassItems = tabs.map { tab ->
                            val label = stringResource(tab.labelRes)
                            GlassNavigationItem(
                                icon = tab.icon,
                                label = label,
                                contentDescription = label,
                                badge = navigationBadge(tab, updateBadge, downloadBadge),
                            )
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            GlassNavigationBar(
                                items = glassItems,
                                selectedIndex = selectedPage,
                                onSelect = { index -> tabs.getOrNull(index)?.let { onTabClick(index, it) } },
                                backdrop = blurBackdrop ?: pageBackdrop,
                            )
                        }
                    } else {
                        BlurredBar(backdrop = blurBackdrop, blurActive = blurActive) {
                            NavigationBar(color = barColor) {
                                tabs.forEachIndexed { index, tab ->
                                    NavigationBarItem(
                                        modifier = Modifier.weight(1f),
                                        selected = selectedPage == index,
                                        onClick = { onTabClick(index, tab) },
                                        icon = tab.icon,
                                        label = stringResource(tab.labelRes),
                                        badge = navigationBadge(tab, updateBadge, downloadBadge),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(
                                WindowInsets.displayCutout.union(WindowInsets.navigationBars)
                                    .only(WindowInsetsSides.Horizontal),
                            ),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        val tabWidth = ((maxWidth - 24.dp) / tabs.size).coerceAtMost(76.dp)
                        FloatingBottomBar(
                            modifier = Modifier
                                .padding(
                                    bottom = 12.dp + WindowInsets.navigationBars.asPaddingValues()
                                        .calculateBottomPadding(),
                                ),
                            selectedIndex = selectedPage,
                            onSelected = { index -> tabs.getOrNull(index)?.let { onTabClick(index, it) } },
                            backdrop = glassBackdrop,
                            tabsCount = tabs.size,
                            isBlurEnabled = enableFloatingBottomBarBlur,
                        ) {
                            tabs.forEachIndexed { index, tab ->
                                val label = stringResource(tab.labelRes)
                                FloatingBottomBarItem(
                                    modifier = Modifier.width(tabWidth),
                                    selected = selectedPage == index,
                                    onClick = { onTabClick(index, tab) },
                                ) {
                                    val badge = navigationBadge(tab, updateBadge, downloadBadge)
                                    val icon: @Composable () -> Unit = {
                                        Icon(
                                            modifier = Modifier.size(22.dp),
                                            imageVector = tab.icon,
                                            contentDescription = null,
                                        )
                                    }
                                    if (badge != null) {
                                        BadgedBox(badge = { badge() }) { icon() }
                                    } else {
                                        icon()
                                    }
                                    Text(
                                        text = label,
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp,
                                        fontWeight = FontWeight.Normal,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (blurBackdrop != null) Modifier.layerBackdrop(blurBackdrop) else Modifier),
            ) {
                pagerContent(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (enableFloatingBottomBar && enableFloatingBottomBarBlur) {
                                Modifier.layerBackdrop(glassBackdrop)
                            } else {
                                Modifier
                            },
                        ),
                    padding.calculateBottomPadding(),
                )
            }
        }
    }
}

private fun HomePage.toTab(): MainTab = when (this) {
    HomePage.UPDATES -> MainTab.Updates
    HomePage.SEARCH -> MainTab.Search
    HomePage.RECOMMENDATIONS -> MainTab.Recommendations
    HomePage.DOWNLOADS -> MainTab.Downloads
}

private val ExploreTabIcon by lazy { MiuixIcons.Symbol.Compass.toImageVector() }
private val CategoryTabIcon by lazy { MiuixIcons.Symbol.GridView.toImageVector() }
private val UpdatesTabIcon by lazy { MiuixIcons.Symbol.Update.toImageVector() }
private val SearchTabIcon by lazy { MiuixIcons.Symbol.Search.toImageVector() }
private val MineTabIcon by lazy { MiuixIcons.Symbol.Profile.toImageVector() }
private val DownloadsTabIcon by lazy { MiuixIcons.Symbol.Download.toImageVector() }

private val MainTab.icon
    get() = when (this) {
        MainTab.Recommendations -> ExploreTabIcon
        MainTab.Category -> CategoryTabIcon
        MainTab.Updates -> UpdatesTabIcon
        MainTab.Search -> SearchTabIcon
        MainTab.Settings -> MineTabIcon
        MainTab.Downloads -> DownloadsTabIcon
    }

private val MainTab.labelRes
    get() = when (this) {
        MainTab.Recommendations -> Res.string.nav_explore
        MainTab.Category -> Res.string.nav_categories
        MainTab.Updates -> Res.string.nav_updates
        MainTab.Search -> Res.string.nav_search
        MainTab.Settings -> Res.string.nav_mine
        MainTab.Downloads -> Res.string.nav_downloads
    }

@Composable
private fun navigationBadge(
    tab: MainTab,
    updateBadge: String?,
    downloadBadge: String?,
): (@Composable () -> Unit)? {
    val label = when (tab) {
        MainTab.Downloads -> downloadBadge
        MainTab.Updates -> updateBadge.takeIf { LocalEnableNavigationBadge.current }
        else -> null
    } ?: return null
    return {
        Badge {
            Text(label)
        }
    }
}

@Composable
private fun MainTabShortcut(tab: MainTab, badge: (@Composable () -> Unit)?, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        val label = stringResource(tab.labelRes)
        if (badge == null) Icon(tab.icon, contentDescription = label)
        else BadgedBox(badge = { badge() }) { Icon(tab.icon, contentDescription = label) }
    }
}

@Stable
class MainPagerState(
    val pagerState: PagerState,
    private val coroutineScope: CoroutineScope,
) {
    var selectedPage by mutableIntStateOf(pagerState.currentPage)
        private set

    var isNavigating by mutableStateOf(false)
        private set

    private var navJob: Job? = null

    fun animateToPage(targetIndex: Int) {
        if (targetIndex == selectedPage) return
        navJob?.cancel()
        selectedPage = targetIndex
        isNavigating = true
        navJob = coroutineScope.launch {
            val myJob = coroutineContext.job
            try {
                pagerState.springAnimateToPage(targetIndex)
            } finally {
                if (navJob == myJob) {
                    isNavigating = false
                    if (pagerState.currentPage != targetIndex) selectedPage = pagerState.currentPage
                }
            }
        }
    }

    /** Sync [selectedPage] to the pager after a manual swipe (when not animating a tab tap). */
    fun syncPage() {
        if (!isNavigating && selectedPage != pagerState.currentPage) selectedPage =
            pagerState.currentPage
    }
}

@Composable
fun rememberMainPagerState(
    pagerState: PagerState,
    coroutineScope: CoroutineScope = rememberCoroutineScope(),
): MainPagerState =
    remember(pagerState, coroutineScope) { MainPagerState(pagerState, coroutineScope) }

@Composable
private fun MainScreenBackHandler(
    mainState: MainPagerState,
    navigator: Navigator,
    homeIndex: Int,
) {
    val isPagerBackHandlerEnabled by remember(homeIndex) {
        derivedStateOf {
            navigator.current() is Route.Main &&
                    navigator.backStackSize() == 1 &&
                    mainState.selectedPage != homeIndex
        }
    }
    val navEventState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = navEventState,
        isBackEnabled = isPagerBackHandlerEnabled,
        onBackCompleted = { mainState.animateToPage(homeIndex) },
    )
}





