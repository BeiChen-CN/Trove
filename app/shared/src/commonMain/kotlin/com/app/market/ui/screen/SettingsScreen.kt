package com.app.market.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.model.download.DownloadPhase
import com.app.market.domain.model.preference.AppLanguage
import com.app.market.domain.model.preference.FdroidMirror
import com.app.market.domain.model.preference.HomePage
import com.app.market.domain.model.update.UpdateSources
import com.app.market.domain.repository.AppLanguageRepository
import com.app.market.domain.repository.CommentSources
import com.app.market.domain.repository.DownloadRepository
import com.app.market.domain.repository.FeaturePreferences
import com.app.market.domain.repository.MainTabId
import com.app.market.domain.repository.RecommendationSources
import com.app.market.domain.repository.ReleaseTokenRepository
import com.app.market.domain.repository.SelfUpdatePreferences
import com.app.market.platform.BackgroundUpdateSettings
import com.app.market.platform.ShareResult
import com.app.market.platform.UiPlatform
import com.app.market.resources.*
import com.app.market.ui.component.*
import com.app.market.ui.navigation.LocalNavigator
import com.app.market.ui.navigation.Route
import com.app.market.ui.navigation.SettingsCategory
import com.app.market.ui.theme.LocalEnableOs4Glass
import com.app.market.ui.util.appSourceLabel
import com.app.market.ui.util.rememberIsWideScreen
import com.app.market.viewmodel.InstallerSettingsUiState
import com.app.market.viewmodel.InstallerSettingsViewModel
import com.app.market.viewmodel.UpdatesUiState
import com.app.market.viewmodel.UpdatesViewModel
import com.app.market.viewmodel.formatSearchDiagnostics
import kotlinx.coroutines.launch
import misc.VersionInfo
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.BackupData
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Favorites
import top.yukonga.miuix.kmp.icon.symbol.FileDownloads
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Recent
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.icon.symbol.Tune
import top.yukonga.miuix.kmp.icon.symbol.Update
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
internal fun SettingsTab(
    updatesViewModel: UpdatesViewModel,
    installerSettingsViewModel: InstallerSettingsViewModel,
    bottomPadding: Dp = 0.dp,
    section: SettingsCategory? = null,
) {
    val navigator = LocalNavigator.current
    val onNavigateDeviceProfile = { navigator.push(Route.DeviceProfile) }
    val onNavigateInstaller = { navigator.push(Route.InstallerSettings) }
    val onNavigateIgnored = { navigator.push(Route.IgnoredApps) }
    val onNavigateManualUpdate = { navigator.push(Route.ManualUpdate) }
    val onNavigateUpdateHistory = { navigator.push(Route.UpdateHistory) }
    val onNavigateSavedPackages = { navigator.push(Route.SavedPackages) }
    val onNavigateDownloadingApps = { navigator.push(Route.DownloadingApps) }
    val onNavigateAbout = { navigator.push(Route.About) }
    val onNavigateTheme = { navigator.push(Route.ThemeSettings) }
    val onNavigateFavorites = { navigator.push(Route.Favorites) }
    val updatesState by updatesViewModel.uiState.collectAsStateWithLifecycle()
    val installerState by installerSettingsViewModel.uiState.collectAsStateWithLifecycle()
    val homePage by updatesViewModel.homePage.collectAsStateWithLifecycle()
    val searchSources by updatesViewModel.searchSources.collectAsStateWithLifecycle()
    val exactSearch by updatesViewModel.exactSearch.collectAsStateWithLifecycle()
    val searchDiagnostics by updatesViewModel.searchDiagnostics.collectAsStateWithLifecycle()
    val diagnosticEvents by updatesViewModel.searchDiagnosticEvents.collectAsStateWithLifecycle()
    val uiPlatform = koinInject<UiPlatform>()
    val appManagementSupported = uiPlatform.packageInstallationSupported
    var showDiagnostics by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    val logSetting = SettingsSearchEntry.Link(stringResource(Res.string.diagnostic_logs),
        stringResource(Res.string.diagnostic_logs_summary), { showLogs = true })
    val showAppComments by updatesViewModel.showAppComments.collectAsStateWithLifecycle()
    val showSameDeveloper by updatesViewModel.showSameDeveloper.collectAsStateWithLifecycle()
    val showPromotions by updatesViewModel.showPromotions.collectAsStateWithLifecycle()
    val detectClipboardLinks by updatesViewModel.detectClipboardLinks.collectAsStateWithLifecycle()
    val stripAppNameSubtitle by updatesViewModel.stripAppNameSubtitle.collectAsStateWithLifecycle()
    val searchCapabilities = searchSources.map { it.capabilities }
    val selectedUpdateSource by updatesViewModel.updateSource.collectAsStateWithLifecycle()
    val features by updatesViewModel.featureSettings.collectAsStateWithLifecycle()
    var sourcePicker by remember { mutableStateOf(false) }
    var searchSourcesPicker by remember { mutableStateOf(false) }
    var tabsPicker by remember { mutableStateOf(false) }
    var pinsPicker by remember { mutableStateOf(false) }
    var githubLogin by remember { mutableStateOf(false) }
    var githubMirrorDialog by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var backupDialog by rememberSaveable { mutableStateOf(false) }
    var backgroundUpdatesDialog by rememberSaveable { mutableStateOf(false) }
    var customRepositoriesDialog by rememberSaveable { mutableStateOf(false) }
    var translationDialog by remember { mutableStateOf(false) }
    val translationSetting = SettingsSearchEntry.Link(stringResource(Res.string.translation_settings),
        stringResource(Res.string.translation_settings_summary), { translationDialog = true })
    var proxyDialog by rememberSaveable { mutableStateOf(false) }
    val proxySetting = SettingsSearchEntry.Link(stringResource(Res.string.source_proxy),
        stringResource(Res.string.source_proxy_summary), { proxyDialog = true })
    val backgroundUpdateSettings = if (appManagementSupported) koinInject<BackgroundUpdateSettings>() else null
    val releaseToken = koinInject<ReleaseTokenRepository>()
    val releaseTokenState by releaseToken.state.collectAsStateWithLifecycle()
    val appLanguagePreferences = koinInject<AppLanguageRepository>()
    val appLanguage by appLanguagePreferences.language.collectAsStateWithLifecycle()
    val languageSetting = SettingsSearchEntry.Dropdown(
        title = stringResource(Res.string.app_language),
        summary = stringResource(Res.string.app_language_summary),
        items = AppLanguage.entries.map { stringResource(it.labelRes) },
        selectedIndex = (appLanguage ?: AppLanguage.SYSTEM).ordinal,
        onSelect = { appLanguagePreferences.setLanguage(AppLanguage.entries[it]) },
    )
    val searchSourcesSetting = SettingsSearchEntry.Link(
        title = stringResource(Res.string.search_sources),
        summary = stringResource(Res.string.search_sources_summary, searchSources.sortedBy { it.ordinal }.map { appSourceLabel(it) }.joinToString()),
        onClick = { searchSourcesPicker = true },
    )
    val customRepositoriesSetting = SettingsSearchEntry.Link(
        title = stringResource(Res.string.source_fdroid_custom),
        summary = stringResource(Res.string.fdroid_repository_summary),
        onClick = { customRepositoriesDialog = true },
    )
    val favoritesSetting = SettingsSearchEntry.Link(
        title = stringResource(Res.string.favorites_title),
        summary = stringResource(Res.string.favorites_summary),
        onClick = onNavigateFavorites,
    )
    val backupSetting = SettingsSearchEntry.Link(
        title = stringResource(Res.string.settings_backup),
        summary = stringResource(Res.string.settings_backup_summary),
        onClick = { backupDialog = true },
    )
    val backgroundUpdatesSetting = SettingsSearchEntry.Link(
        title = stringResource(Res.string.background_updates),
        summary = stringResource(Res.string.background_updates_summary),
        onClick = { backgroundUpdatesDialog = true },
    ).takeIf { backgroundUpdateSettings != null }

    val githubAccountSetting = SettingsSearchEntry.Link(
        title = stringResource(Res.string.github_login),
        summary = if (releaseTokenState.loggedIn) {
            stringResource(Res.string.github_login_signed_in, releaseTokenState.login.ifBlank { "-" })
        } else stringResource(Res.string.github_login_summary),
        onClick = { githubLogin = true },
    )
    val engineSetting = if (appManagementSupported) SettingsSearchEntry.Switch(
        stringResource(Res.string.system_downloader), stringResource(Res.string.system_downloader_summary),
        installerState.systemDownloadEnabled, installerSettingsViewModel::setSystemDownloadEnabled,
    ) else null
    val searchEntries = listOfNotNull(searchSourcesSetting, proxySetting, engineSetting, favoritesSetting, customRepositoriesSetting,
        translationSetting, logSetting, backupSetting, backgroundUpdatesSetting, languageSetting, githubAccountSetting) + settingsSearchEntries(
        features = features,
        updatesState = updatesState,
        installerState = installerState,
        installerSettingsViewModel = installerSettingsViewModel,
        showAppComments = showAppComments,
        stripAppNameSubtitle = stripAppNameSubtitle,
        detectClipboardLinks = detectClipboardLinks,
        exactSearch = exactSearch,
        searchDiagnostics = searchDiagnostics,
        onOpenDiagnostics = { showDiagnostics = true },
        updatesViewModel = updatesViewModel,
        onNavigateTheme = onNavigateTheme,
        onNavigateDeviceProfile = onNavigateDeviceProfile,
        onNavigateInstaller = onNavigateInstaller,
        onNavigateDownloadingApps = onNavigateDownloadingApps,
        onNavigateSavedPackages = onNavigateSavedPackages,
        onNavigateUpdateHistory = onNavigateUpdateHistory,
        onNavigateIgnored = onNavigateIgnored,
        onNavigateManualUpdate = onNavigateManualUpdate,
        onNavigateAbout = onNavigateAbout,
        onOpenGithubMirror = { githubMirrorDialog = true },
    )

    val downloadTasks = koinInject<DownloadRepository>().taskStates.collectAsStateWithLifecycle()
    val activeDownloadCount by remember(downloadTasks) {
        derivedStateOf {
            downloadTasks.value.values.count {
                it.phase == DownloadPhase.QUEUED ||
                    it.phase == DownloadPhase.DOWNLOADING ||
                    it.phase == DownloadPhase.FINALIZING
            }
        }
    }
    val os4GlassEnabled = LocalEnableOs4Glass.current && isRuntimeShaderSupported()
    val isWideScreen = rememberIsWideScreen()
    var showAdvancedDiagnostics by rememberSaveable { mutableStateOf(false) }
    var wideSelectedCategory by rememberSaveable { mutableStateOf(SettingsCategory.SOURCES) }
    val activeCategory = section ?: if (isWideScreen) wideSelectedCategory else null

    val renderSectionContent: LazyListScope.(SettingsCategory) -> Unit = { targetSection ->
        when (targetSection) {
            SettingsCategory.SOURCES -> {
                item(key = "src-basic-title") {
                    SectionTitle(text = stringResource(Res.string.settings_sources_basic), topPadding = 0.dp)
                }
                settingsRows(buildList {
                    add(SettingsRow("recommendations") {
                        AppDropdownPreference(title = stringResource(Res.string.recommendation_source),
                            summary = stringResource(Res.string.recommendation_source_summary),
                            items = RecommendationSources.map { appSourceLabel(it) },
                            selectedIndex = RecommendationSources.indexOf(features.recommendationSource),
                            onSelectedIndexChange = { updatesViewModel.setRecommendationSource(RecommendationSources[it]) })
                    })
                    add(SettingsRow("recommendation-updates") {
                        SwitchPreference(title = stringResource(Res.string.recommendation_updates),
                            summary = stringResource(Res.string.recommendation_updates_summary),
                            checked = features.showRecommendationUpdates,
                            onCheckedChange = updatesViewModel::setShowRecommendationUpdates)
                    })
                    add(SettingsRow("comments-source") {
                        val options = listOf(null) + CommentSources
                        AppDropdownPreference(title = stringResource(Res.string.comment_source),
                            summary = stringResource(Res.string.comment_source_summary),
                            items = options.map { it?.let { source -> appSourceLabel(source) } ?: stringResource(Res.string.follow_app_source) },
                            selectedIndex = options.indexOf(features.commentSource),
                            onSelectedIndexChange = { updatesViewModel.setCommentSource(options[it]) })
                    })
                    add(SettingsRow("fdroid-mirror") {
                        AppDropdownPreference(
                            title = stringResource(Res.string.fdroid_mirror),
                            summary = stringResource(Res.string.fdroid_mirror_summary),
                            items = FdroidMirror.entries.map { fdroidMirrorLabel(it) },
                            selectedIndex = features.fdroidMirror.ordinal,
                            onSelectedIndexChange = { updatesViewModel.setFdroidMirror(FdroidMirror.entries[it]) },
                        )
                    })
                    add(SettingsRow("fdroid-custom") { SettingsSearchRow(customRepositoriesSetting) })
                })

                item(key = "src-search-title") {
                    SectionTitle(text = stringResource(Res.string.settings_sources_search_display))
                }
                settingsRows(buildList {
                    add(SettingsRow("search") { SettingsSearchRow(searchSourcesSetting) })
                    add(SettingsRow("exact-search") {
                        SwitchPreference(title = stringResource(Res.string.exact_search),
                            summary = stringResource(Res.string.exact_search_summary), checked = exactSearch,
                            onCheckedChange = updatesViewModel::setExactSearch)
                    })
                    add(SettingsRow("clipboard-links") {
                        SwitchPreference(title = stringResource(Res.string.clipboard_link_detect),
                            summary = stringResource(Res.string.clipboard_link_detect_summary),
                            checked = detectClipboardLinks,
                            onCheckedChange = updatesViewModel::setDetectClipboardLinks)
                    })
                    add(SettingsRow("comments") {
                        SwitchPreference(title = stringResource(Res.string.show_app_comments),
                            summary = stringResource(Res.string.show_app_comments_summary), checked = showAppComments,
                            onCheckedChange = updatesViewModel::setShowAppComments)
                    })
                    if (searchCapabilities.any { it.supportsSameDeveloperApps }) add(SettingsRow("same-developer") {
                        SwitchPreference(title = stringResource(Res.string.show_same_developer),
                            summary = stringResource(Res.string.show_same_developer_summary), checked = showSameDeveloper,
                            onCheckedChange = updatesViewModel::setShowSameDeveloper)
                    })
                    if (searchCapabilities.any { it.supportsPromotions }) add(SettingsRow("promotions") {
                        SwitchPreference(title = stringResource(Res.string.show_promotions),
                            summary = stringResource(Res.string.show_promotions_summary), checked = showPromotions,
                            onCheckedChange = updatesViewModel::setShowPromotions)
                    })
                    if (searchCapabilities.any { it.supportsSearchAdsFilter }) add(SettingsRow("ads") {
                        SwitchPreference(title = stringResource(Res.string.remove_search_ads),
                            summary = stringResource(Res.string.remove_search_ads_summary), checked = updatesState.removeSearchAds,
                            onCheckedChange = updatesViewModel::setRemoveSearchAds)
                    })
                    if (searchCapabilities.any { it.supportsQuickAppFilter }) add(SettingsRow("quick-games") {
                        SwitchPreference(title = stringResource(Res.string.filter_quick_games),
                            summary = stringResource(Res.string.filter_quick_games_summary), checked = updatesState.filterQuickGames,
                            onCheckedChange = updatesViewModel::setFilterQuickGames)
                    })
                    if (searchCapabilities.any { it.supportsReservationFilter }) add(SettingsRow("reservations") {
                        SwitchPreference(title = stringResource(Res.string.filter_reservation_apps),
                            summary = stringResource(Res.string.filter_reservation_apps_summary), checked = updatesState.filterReservationApps,
                            onCheckedChange = updatesViewModel::setFilterReservationApps)
                    })
                })

                item(key = "src-network-title") {
                    SectionTitle(text = stringResource(Res.string.settings_sources_network_account))
                }
                settingsRows(buildList {
                    add(SettingsRow("source-proxy") { SettingsSearchRow(proxySetting) })
                    add(SettingsRow("translation") { SettingsSearchRow(translationSetting) })
                    add(SettingsRow("github-login") { SettingsSearchRow(githubAccountSetting) })
                    add(SettingsRow("device") {
                        ArrowPreference(title = stringResource(Res.string.device_profile), summary = stringResource(Res.string.device_profile_summary),
                            onClick = onNavigateDeviceProfile)
                    })
                })

                item(key = "src-diag-header") {
                    CollapsibleSectionHeader(
                        title = stringResource(Res.string.settings_sources_advanced_diag),
                        expanded = showAdvancedDiagnostics,
                        hint = stringResource(
                            if (showAdvancedDiagnostics) Res.string.settings_collapse_section
                            else Res.string.settings_expand_section
                        ),
                        onToggle = { showAdvancedDiagnostics = !showAdvancedDiagnostics },
                    )
                }
                if (showAdvancedDiagnostics) {
                    settingsRows(listOf(
                        SettingsRow("search-diagnostics") {
                            SwitchPreference(title = stringResource(Res.string.search_diagnostics),
                                summary = stringResource(Res.string.search_diagnostics_summary), checked = searchDiagnostics,
                                onCheckedChange = updatesViewModel::setSearchDiagnostics)
                        },
                        SettingsRow("search-diagnostics-view") {
                            ArrowPreference(title = stringResource(Res.string.search_diagnostics_view),
                                summary = stringResource(Res.string.search_diagnostics_view_summary),
                                onClick = { showDiagnostics = true })
                        },
                    ))
                }
            }
            SettingsCategory.UPDATES -> {
                if (appManagementSupported || backgroundUpdatesSetting != null) {
                    item(key = "upd-strategy-title") {
                        SectionTitle(text = stringResource(Res.string.settings_updates_strategy), topPadding = 0.dp)
                    }
                    settingsRows(buildList {
                        backgroundUpdatesSetting?.let { setting ->
                            add(SettingsRow("background-updates") { SettingsSearchRow(setting) })
                        }
                        if (appManagementSupported) {
                            add(SettingsRow("self-update-on-launch") {
                                val selfUpdatePreferences = koinInject<SelfUpdatePreferences>()
                                val scope = rememberCoroutineScope()
                                val checkOnLaunch by selfUpdatePreferences.checkOnLaunch.collectAsStateWithLifecycle(initialValue = false)
                                SwitchPreference(title = stringResource(Res.string.self_update_on_launch),
                                    summary = stringResource(Res.string.self_update_on_launch_summary),
                                    checked = checkOnLaunch,
                                    onCheckedChange = { enabled -> scope.launch { selfUpdatePreferences.setCheckOnLaunch(enabled) } })
                            })
                            add(SettingsRow("aggregate") {
                                SwitchPreference(title = stringResource(Res.string.aggregate_updates),
                                    summary = stringResource(Res.string.aggregate_updates_summary), checked = features.aggregateUpdates,
                                    onCheckedChange = updatesViewModel::setAggregateUpdates)
                            })
                            if (features.aggregateUpdates) {
                                add(SettingsRow("aggregate-sources") {
                                    ArrowPreference(title = stringResource(Res.string.aggregate_sources),
                                        summary = stringResource(Res.string.aggregate_sources_summary, features.aggregateSources.size), onClick = { sourcePicker = true })
                                })
                                add(SettingsRow("update-check-timeout") {
                                    val choices = (UpdateCheckTimeoutChoices + features.aggregateSourceTimeoutSeconds).distinct().sorted()
                                    AppDropdownPreference(title = stringResource(Res.string.update_check_timeout),
                                        summary = stringResource(Res.string.update_check_timeout_summary),
                                        items = choices.map { stringResource(Res.string.update_check_timeout_seconds, it) },
                                        selectedIndex = choices.indexOf(features.aggregateSourceTimeoutSeconds).coerceAtLeast(0),
                                        onSelectedIndexChange = { updatesViewModel.setAggregateSourceTimeoutSeconds(choices[it]) })
                                })
                                add(SettingsRow("prereleases") {
                                    SwitchPreference(title = stringResource(Res.string.include_prerelease_updates),
                                        summary = stringResource(Res.string.include_prerelease_updates_summary), checked = features.includePrereleaseUpdates,
                                        onCheckedChange = updatesViewModel::setIncludePrereleaseUpdates)
                                })
                                add(SettingsRow("pins") {
                                    ArrowPreference(title = stringResource(Res.string.pinned_sources),
                                        summary = stringResource(Res.string.pinned_sources_summary, features.preferredUpdateSources.size), onClick = { pinsPicker = true })
                                })
                            } else add(SettingsRow("update-source") {
                                AppDropdownPreference(title = stringResource(Res.string.update_source),
                                    summary = stringResource(Res.string.update_source_summary), items = UpdateSources.map { appSourceLabel(it) },
                                    selectedIndex = UpdateSources.indexOf(selectedUpdateSource).coerceAtLeast(0),
                                    onSelectedIndexChange = { updatesViewModel.setUpdateSource(UpdateSources[it]) })
                            })
                            add(SettingsRow("system-apps") {
                                SwitchPreference(title = stringResource(Res.string.show_system_apps),
                                    summary = stringResource(Res.string.show_system_apps_summary), checked = updatesState.showSystemUpdates,
                                    onCheckedChange = updatesViewModel::setShowSystemUpdates)
                            })
                            if (installerState.deltaUpdateSupported && (features.aggregateUpdates || selectedUpdateSource.capabilities.supportsDeltaUpdates)) {
                                add(SettingsRow("delta") {
                                    SwitchPreference(title = stringResource(Res.string.installer_delta_update),
                                        summary = stringResource(Res.string.installer_delta_update_summary), checked = installerState.deltaUpdateEnabled,
                                        onCheckedChange = installerSettingsViewModel::setDeltaUpdateEnabled)
                                })
                                if (installerState.deltaUpdateEnabled) add(SettingsRow("delta-fallback") {
                                    SwitchPreference(title = stringResource(Res.string.installer_delta_fallback_notice),
                                        summary = stringResource(Res.string.installer_delta_fallback_notice_summary), checked = installerState.deltaFallbackNoticeEnabled,
                                        onCheckedChange = installerSettingsViewModel::setDeltaFallbackNoticeEnabled)
                                })
                            }
                        }
                    })
                }
                if (appManagementSupported) {
                    item(key = "upd-manage-title") {
                        SectionTitle(text = stringResource(Res.string.settings_updates_manage))
                    }
                    settingsRows(listOf(
                        SettingsRow("ignored") {
                            ArrowPreference(title = stringResource(Res.string.ignored_apps), summary = stringResource(Res.string.ignored_apps_summary), onClick = onNavigateIgnored)
                        },
                        SettingsRow("manual") {
                            ArrowPreference(title = stringResource(Res.string.manual_update), summary = stringResource(Res.string.manual_update_summary), onClick = onNavigateManualUpdate)
                        },
                        SettingsRow("history") {
                            ArrowPreference(title = stringResource(Res.string.update_history), summary = stringResource(Res.string.update_history_summary), onClick = onNavigateUpdateHistory)
                        },
                    ))
                }
            }
            SettingsCategory.DOWNLOADS -> {
                item(key = "dl-strategy-title") {
                    SectionTitle(text = stringResource(Res.string.settings_downloads_strategy), topPadding = 0.dp)
                }
                settingsRows(buildList {
                    add(SettingsRow("github-mirror") {
                        ArrowPreference(title = stringResource(Res.string.github_release_mirror),
                            summary = stringResource(Res.string.github_release_mirror_summary),
                            onClick = { githubMirrorDialog = true })
                    })
                    if (installerState.downloadConcurrencySupported) add(SettingsRow("download-concurrency") {
                        val choices = (1..8).toList()
                        AppDropdownPreference(title = stringResource(Res.string.download_concurrency),
                            summary = stringResource(Res.string.download_concurrency_summary),
                            items = choices.map { it.toString() },
                            selectedIndex = choices.indexOf(installerState.downloadConcurrency).coerceAtLeast(0),
                            onSelectedIndexChange = { installerSettingsViewModel.setDownloadConcurrency(choices[it]) })
                    })
                    if (appManagementSupported) {
                        add(SettingsRow("network-policy") {
                            SwitchPreference(title = stringResource(Res.string.only_unmetered_downloads),
                                summary = stringResource(Res.string.only_unmetered_downloads_summary), checked = features.onlyUnmeteredDownloads,
                                onCheckedChange = updatesViewModel::setOnlyUnmeteredDownloads)
                        })
                        if (!features.onlyUnmeteredDownloads) {
                            add(SettingsRow("metered-prompt") {
                                SwitchPreference(title = stringResource(Res.string.metered_download_prompt),
                                    summary = stringResource(Res.string.metered_download_prompt_summary),
                                    checked = features.meteredDownloadPrompt,
                                    onCheckedChange = updatesViewModel::setMeteredDownloadPrompt)
                            })
                        }
                        if (engineSetting != null) add(SettingsRow("system-downloader") { SettingsSearchRow(engineSetting) })
                        if (installerState.parallelDownloadSupported) {
                            add(SettingsRow("parallel-download") {
                                SwitchPreference(title = stringResource(Res.string.parallel_download),
                                    summary = stringResource(Res.string.parallel_download_summary),
                                    checked = installerState.parallelDownloadEnabled,
                                    onCheckedChange = installerSettingsViewModel::setParallelDownloadEnabled)
                            })
                            if (installerState.parallelDownloadEnabled) add(SettingsRow("parallel-connections") {
                                val choices = (2..8).toList()
                                AppDropdownPreference(title = stringResource(Res.string.parallel_download_connections),
                                    summary = stringResource(Res.string.parallel_download_connections_summary),
                                    items = choices.map { it.toString() },
                                    selectedIndex = choices.indexOf(installerState.parallelDownloadConnections).coerceAtLeast(0),
                                    onSelectedIndexChange = { installerSettingsViewModel.setParallelDownloadConnections(choices[it]) })
                            })
                        }
                    }
                })
                item(key = "dl-queue-title") {
                    SectionTitle(text = stringResource(Res.string.settings_downloads_queue_install))
                }
                settingsRows(buildList {
                    add(SettingsRow("downloading") {
                        ArrowPreference(title = stringResource(Res.string.downloading_apps), summary = stringResource(Res.string.downloading_apps_summary), onClick = onNavigateDownloadingApps)
                    })
                    add(SettingsRow("saved") {
                        ArrowPreference(title = stringResource(Res.string.saved_packages), summary = stringResource(Res.string.saved_packages_summary), onClick = onNavigateSavedPackages)
                    })
                    if (appManagementSupported) {
                        add(SettingsRow("installer") {
                            ArrowPreference(title = stringResource(Res.string.installer_section), summary = stringResource(Res.string.installer_section_summary), onClick = onNavigateInstaller)
                        })
                        add(SettingsRow("delete-apk") {
                            SwitchPreference(title = stringResource(Res.string.installer_delete_after_update),
                                summary = stringResource(Res.string.installer_delete_after_update_summary), checked = installerState.deleteAfterUpdate,
                                onCheckedChange = installerSettingsViewModel::setDeleteAfterUpdate)
                        })
                        if (installerState.focusNotificationSupported) add(SettingsRow("focus-notification") {
                            SwitchPreference(title = stringResource(if (installerState.xiaomiIslandSupported) Res.string.xiaomi_island_optimization else Res.string.focus_notification_optimization),
                                summary = stringResource(Res.string.xiaomi_island_optimization_summary), checked = installerState.xiaomiIslandOptimizationEnabled,
                                onCheckedChange = installerSettingsViewModel::setXiaomiIslandOptimizationEnabled)
                        })
                    }
                })
            }
            SettingsCategory.APPEARANCE -> settingsRows(listOf(
                SettingsRow("tabs") {
                    ArrowPreference(title = stringResource(Res.string.hidden_main_tabs),
                        summary = stringResource(Res.string.hidden_main_tabs_summary), onClick = { tabsPicker = true })
                },
                SettingsRow("home") {
                    val options = if (appManagementSupported) listOf(HomePage.RECOMMENDATIONS, HomePage.UPDATES, HomePage.SEARCH, HomePage.DOWNLOADS)
                        else listOf(HomePage.RECOMMENDATIONS, HomePage.SEARCH, HomePage.DOWNLOADS)
                    AppDropdownPreference(title = stringResource(Res.string.home_page), summary = stringResource(Res.string.home_page_summary),
                        items = options.map { stringResource(it.labelRes) }, selectedIndex = options.indexOf(homePage).coerceAtLeast(0),
                        onSelectedIndexChange = {
                            val selected = options[it]
                            if (selected == HomePage.DOWNLOADS && MainTabId.DOWNLOADS in features.hiddenMainTabs) {
                                updatesViewModel.setHiddenMainTabs(features.hiddenMainTabs - MainTabId.DOWNLOADS)
                            }
                            updatesViewModel.setHomePage(selected)
                        })
                },
                SettingsRow("name") {
                    SwitchPreference(title = stringResource(Res.string.strip_name_subtitle), summary = stringResource(Res.string.strip_name_subtitle_summary),
                        checked = stripAppNameSubtitle, onCheckedChange = updatesViewModel::setStripAppNameSubtitle)
                },
                SettingsRow("theme") {
                    ArrowPreference(title = stringResource(Res.string.theme), summary = stringResource(Res.string.theme_summary), onClick = onNavigateTheme)
                },
                SettingsRow("app-language") {
                    AppDropdownPreference(
                        title = languageSetting.title,
                        summary = languageSetting.summary,
                        items = languageSetting.items,
                        selectedIndex = languageSetting.selectedIndex,
                        onSelectedIndexChange = languageSetting.onSelect,
                    )
                },
            ))
            SettingsCategory.DATA -> settingsRows(listOf(
                SettingsRow("settings-backup") { SettingsSearchRow(backupSetting) },
                SettingsRow("diagnostic-logs") { SettingsSearchRow(logSetting) },
            ))
        }
    }

    val renderHub: LazyListScope.(Boolean) -> Unit = { dualPane ->
        item(key = "settings-search") {
            InputField(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                onSearch = {},
                expanded = searchQuery.isNotBlank(),
                onExpandedChange = {},
                label = stringResource(Res.string.settings_search),
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            )
        }
        if (searchQuery.isBlank()) {
            // 方案 A：顶部 2×2 快捷工作台瓷砖
            item(key = "quick-tiles-row-1") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsQuickTile(
                        title = stringResource(Res.string.settings_tile_downloads),
                        summary = if (activeDownloadCount > 0) {
                            stringResource(Res.string.settings_tile_downloads_active, activeDownloadCount)
                        } else {
                            stringResource(Res.string.settings_tile_downloads_idle)
                        },
                        icon = MiuixIcons.Symbol.FileDownloads,
                        accent = Color(0xFF2563EB),
                        onClick = onNavigateDownloadingApps,
                        modifier = Modifier.weight(1f),
                    )
                    SettingsQuickTile(
                        title = stringResource(Res.string.settings_tile_favorites),
                        summary = stringResource(Res.string.settings_tile_favorites_summary),
                        icon = MiuixIcons.Symbol.Favorites,
                        accent = Color(0xFFD97706),
                        onClick = onNavigateFavorites,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            item(key = "quick-tiles-row-2") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsQuickTile(
                        title = stringResource(Res.string.settings_tile_saved_packages),
                        summary = stringResource(Res.string.settings_tile_saved_summary),
                        icon = MiuixIcons.Symbol.Folder,
                        accent = Color(0xFF059669),
                        onClick = onNavigateSavedPackages,
                        modifier = Modifier.weight(1f),
                    )
                    if (appManagementSupported) {
                        SettingsQuickTile(
                            title = stringResource(Res.string.settings_tile_history),
                            summary = stringResource(Res.string.settings_tile_history_summary),
                            icon = MiuixIcons.Symbol.Recent,
                            accent = Color(0xFF7C3AED),
                            onClick = onNavigateUpdateHistory,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            val onOpenCategory: (SettingsCategory) -> Unit = { category ->
                if (dualPane) wideSelectedCategory = category
                else navigator.push(Route.SettingsSection(category))
            }

            item(key = "hub-content-title") {
                SectionTitle(text = stringResource(Res.string.settings_group_content_services))
            }
            val contentRows = buildList {
                add(SettingsRow("cat-sources") {
                    val selected = dualPane && wideSelectedCategory == SettingsCategory.SOURCES
                    ArrowPreference(
                        title = stringResource(SettingsCategory.SOURCES.labelRes),
                        summary = stringResource(
                            Res.string.settings_sources_summary,
                            appSourceLabel(features.recommendationSource),
                            searchSources.size,
                        ),
                        startAction = {
                            SettingsCategoryBadge(MiuixIcons.Symbol.Tune, Color(0xFF2563EB))
                        },
                        onClick = { onOpenCategory(SettingsCategory.SOURCES) },
                        modifier = if (selected) Modifier.background(MiuixTheme.colorScheme.primary.copy(alpha = 0.1f)) else Modifier,
                    )
                })
                if (appManagementSupported) add(SettingsRow("cat-updates") {
                    val selected = dualPane && wideSelectedCategory == SettingsCategory.UPDATES
                    ArrowPreference(
                        title = stringResource(SettingsCategory.UPDATES.labelRes),
                        summary = if (features.aggregateUpdates) {
                            stringResource(Res.string.settings_updates_summary_aggregate, features.aggregateSources.size)
                        } else {
                            stringResource(Res.string.settings_updates_summary_single, appSourceLabel(selectedUpdateSource))
                        },
                        startAction = {
                            SettingsCategoryBadge(MiuixIcons.Symbol.Update, Color(0xFF059669))
                        },
                        onClick = { onOpenCategory(SettingsCategory.UPDATES) },
                        modifier = if (selected) Modifier.background(MiuixTheme.colorScheme.primary.copy(alpha = 0.1f)) else Modifier,
                    )
                })
                add(SettingsRow("cat-downloads") {
                    val selected = dualPane && wideSelectedCategory == SettingsCategory.DOWNLOADS
                    ArrowPreference(
                        title = stringResource(SettingsCategory.DOWNLOADS.labelRes),
                        summary = stringResource(
                            Res.string.settings_downloads_summary,
                            installerState.downloadConcurrency,
                            stringResource(
                                if (features.onlyUnmeteredDownloads) Res.string.settings_downloads_wifi_only
                                else Res.string.settings_downloads_any_network
                            ),
                        ),
                        startAction = {
                            SettingsCategoryBadge(MiuixIcons.Symbol.Download, Color(0xFF0284C7))
                        },
                        onClick = { onOpenCategory(SettingsCategory.DOWNLOADS) },
                        modifier = if (selected) Modifier.background(MiuixTheme.colorScheme.primary.copy(alpha = 0.1f)) else Modifier,
                    )
                })
            }
            settingsRows(contentRows)

            item(key = "hub-personal-title") {
                SectionTitle(text = stringResource(Res.string.settings_group_personal_system))
            }
            val personalRows = listOf(
                SettingsRow("cat-appearance") {
                    val selected = dualPane && wideSelectedCategory == SettingsCategory.APPEARANCE
                    ArrowPreference(
                        title = stringResource(SettingsCategory.APPEARANCE.labelRes),
                        summary = stringResource(
                            if (os4GlassEnabled) Res.string.settings_appearance_summary_glass
                            else Res.string.settings_appearance_summary_standard
                        ),
                        startAction = {
                            SettingsCategoryBadge(MiuixIcons.Symbol.Theme, Color(0xFF7C3AED))
                        },
                        onClick = { onOpenCategory(SettingsCategory.APPEARANCE) },
                        modifier = if (selected) Modifier.background(MiuixTheme.colorScheme.primary.copy(alpha = 0.1f)) else Modifier,
                    )
                },
                SettingsRow("cat-data") {
                    val selected = dualPane && wideSelectedCategory == SettingsCategory.DATA
                    ArrowPreference(
                        title = stringResource(SettingsCategory.DATA.labelRes),
                        summary = stringResource(Res.string.settings_data_summary),
                        startAction = {
                            SettingsCategoryBadge(MiuixIcons.Symbol.BackupData, Color(0xFF64748B))
                        },
                        onClick = { onOpenCategory(SettingsCategory.DATA) },
                        modifier = if (selected) Modifier.background(MiuixTheme.colorScheme.primary.copy(alpha = 0.1f)) else Modifier,
                    )
                },
                SettingsRow("about") {
                    ArrowPreference(
                        title = stringResource(Res.string.about),
                        summary = stringResource(
                            Res.string.settings_about_version_summary,
                            VersionInfo.VERSION_NAME,
                            VersionInfo.VERSION_CODE,
                        ),
                        startAction = {
                            SettingsCategoryBadge(MiuixIcons.Symbol.Info, Color(0xFF475569))
                        },
                        onClick = onNavigateAbout,
                    )
                },
            )
            settingsRows(personalRows)
        } else {
            val query = searchQuery.trim()
            val entries = searchEntries.filter { entry ->
                entry.title.contains(query, ignoreCase = true) ||
                    entry.summary?.contains(query, ignoreCase = true) == true ||
                    (entry === languageSetting && languageSetting.items.any { it.contains(query, ignoreCase = true) })
            }
            if (entries.isEmpty()) {
                item(key = "settings-search-empty") {
                    EmptyState(
                        text = stringResource(Res.string.settings_search_no_results),
                        icon = MiuixIcons.Symbol.Search,
                        modifier = Modifier.padding(vertical = 40.dp),
                    )
                }
            } else {
                itemsIndexed(entries, key = { index, entry -> "search-$index-${entry.title}" }) { index, entry ->
                    CardSegmentContainer(isFirst = index == 0, isLast = index == entries.lastIndex) {
                        SettingsSearchRow(entry)
                    }
                }
            }
        }
    }

    if (section == null) {
        MainTabScaffold(title = stringResource(Res.string.nav_mine)) { top, backdrop, scroll ->
            if (isWideScreen) {
                Row(modifier = Modifier.fillMaxSize().then(backdrop)) {
                    LazyColumn(
                        modifier = Modifier
                            .width(360.dp)
                            .fillMaxHeight()
                            .scrollEndHaptic()
                            .overScrollVertical(),
                        contentPadding = PaddingValues(
                            top = top + PageVerticalPadding,
                            bottom = bottomPadding + PageVerticalPadding,
                        ),
                    ) {
                        renderHub(true)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(1.dp)
                            .background(MiuixTheme.colorScheme.dividerLine),
                    )
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .scrollEndHaptic()
                            .overScrollVertical()
                            .nestedScroll(scroll.nestedScrollConnection),
                        contentPadding = PaddingValues(
                            top = top + PageVerticalPadding,
                            bottom = bottomPadding + PageVerticalPadding,
                        ),
                    ) {
                        val effectiveCategory = activeCategory ?: SettingsCategory.SOURCES
                        item(key = "detail-title-${effectiveCategory.name}") {
                            SectionTitle(
                                text = stringResource(effectiveCategory.labelRes),
                                topPadding = 0.dp,
                            )
                        }
                        renderSectionContent(effectiveCategory)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().then(backdrop).scrollEndHaptic().overScrollVertical()
                        .nestedScroll(scroll.nestedScrollConnection),
                    contentPadding = PaddingValues(
                        top = top + PageVerticalPadding,
                        bottom = bottomPadding + PageVerticalPadding,
                    ),
                ) {
                    renderHub(false)
                }
            }
        }
    } else {
        MarketScaffold(title = stringResource(section.labelRes), onBack = navigator::pop) { padding, backdrop, scroll ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().then(backdrop).scrollEndHaptic().overScrollVertical()
                    .nestedScroll(scroll.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + PageVerticalPadding,
                    bottom = padding.calculateBottomPadding() + PageVerticalPadding,
                ),
            ) {
                renderSectionContent(section)
            }
        }
    }
    if (showLogs) LogSettingsDialog(onDismiss = { showLogs = false })
    if (showDiagnostics) {
        val report = formatSearchDiagnostics(diagnosticEvents)
        val copiedText = stringResource(Res.string.search_diagnostics_copied)
        val failedText = stringResource(Res.string.share_failed)
        AppDialog(show = true, title = stringResource(Res.string.search_diagnostics_view),
            onDismissRequest = { showDiagnostics = false }) {
            Column {
                Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(if (report.isEmpty()) stringResource(Res.string.search_diagnostics_empty) else report)
                }
                Row(Modifier.fillMaxWidth()) {
                    AppTextButton(modifier = Modifier.weight(1f), text = stringResource(Res.string.search_diagnostics_clear),
                        onClick = updatesViewModel::clearSearchDiagnostics)
                    AppTextButton(modifier = Modifier.weight(1f), text = stringResource(Res.string.search_diagnostics_share),
                        enabled = report.isNotEmpty(), onClick = {
                            when (uiPlatform.shareText(report)) {
                                ShareResult.Shared -> Unit
                                ShareResult.Copied -> uiPlatform.showToast(copiedText)
                                ShareResult.Failed, ShareResult.Unsupported -> uiPlatform.showToast(failedText)
                            }
                        })
                }
                AppTextButton(text = stringResource(Res.string.confirm), onClick = { showDiagnostics = false })
            }
        }
    }
    if (proxyDialog) SourceProxyDialog(onDismiss = { proxyDialog = false })
    if (translationDialog) TranslationSettingsDialog(onDismiss = { translationDialog = false })
    if (searchSourcesPicker) {
        SearchSourcesDialog(searchSources, updatesViewModel::setSearchSources, { searchSourcesPicker = false })
    }
    if (sourcePicker) {
        AggregateSourcesDialog(
            selected = features.aggregateSourceOrder.filter { it in features.aggregateSources },
            onSave = updatesViewModel::setAggregateSourceOrder,
            onDismiss = { sourcePicker = false },
        )
    }
    if (tabsPicker) {
        HiddenMainTabsDialog(
            hidden = features.hiddenMainTabs,
            appManagementSupported = appManagementSupported,
            onSave = { hidden ->
                val (nextHome, nextHidden) = resolveVisibleHome(homePage, hidden, appManagementSupported)
                if (nextHome != homePage) updatesViewModel.setHomePage(nextHome)
                updatesViewModel.setHiddenMainTabs(nextHidden)
            },
            onDismiss = { tabsPicker = false },
        )
    }
    if (pinsPicker) PinnedSourcesDialog(features.preferredUpdateSources, updatesViewModel::setPreferredUpdateSource, { pinsPicker = false })
    if (githubLogin) {
        GitHubLoginDialog(repository = releaseToken, onDismissRequest = { githubLogin = false })
    }
    if (githubMirrorDialog) {
        GithubMirrorDialog(features.githubReleaseMirror, updatesViewModel::setGithubReleaseMirror) { githubMirrorDialog = false }
    }
    if (backupDialog) SettingsBackupDialog({ backupDialog = false })
    if (customRepositoriesDialog) CustomFdroidRepositoriesDialog({ customRepositoriesDialog = false })
    if (backgroundUpdatesDialog && backgroundUpdateSettings != null) {
        BackgroundUpdateDialog(backgroundUpdateSettings, uiPlatform, { backgroundUpdatesDialog = false })
    }
}

private data class SettingsRow(val key: String, val content: @Composable () -> Unit)

private val AppLanguage.labelRes: StringResource
    get() = when (this) {
        AppLanguage.SYSTEM -> Res.string.app_language_system
        AppLanguage.SIMPLIFIED_CHINESE -> Res.string.app_language_zh_cn
        AppLanguage.TRADITIONAL_CHINESE_TAIWAN -> Res.string.app_language_zh_tw
        AppLanguage.TRADITIONAL_CHINESE_HONG_KONG -> Res.string.app_language_zh_hk
        AppLanguage.ENGLISH -> Res.string.app_language_en
    }

@Composable
private fun fdroidMirrorLabel(mirror: FdroidMirror): String = stringResource(when (mirror) {
    FdroidMirror.OFFICIAL -> Res.string.fdroid_mirror_official
    FdroidMirror.TUNA -> Res.string.fdroid_mirror_tuna
    FdroidMirror.NJU -> Res.string.fdroid_mirror_nju
})

private sealed interface SettingsSearchEntry {
    val title: String
    val summary: String?

    data class Switch(
        override val title: String,
        override val summary: String?,
        val checked: Boolean,
        val onChecked: (Boolean) -> Unit,
    ) : SettingsSearchEntry

    data class Dropdown(
        override val title: String,
        override val summary: String?,
        val items: List<String>,
        val selectedIndex: Int,
        val onSelect: (Int) -> Unit,
    ) : SettingsSearchEntry

    data class Link(
        override val title: String,
        override val summary: String?,
        val onClick: () -> Unit,
    ) : SettingsSearchEntry
}

@Composable
private fun SettingsSearchRow(entry: SettingsSearchEntry) {
    when (entry) {
        is SettingsSearchEntry.Switch -> SwitchPreference(
            title = entry.title,
            summary = entry.summary,
            checked = entry.checked,
            onCheckedChange = entry.onChecked,
        )

        is SettingsSearchEntry.Dropdown -> AppDropdownPreference(
            items = entry.items,
            selectedIndex = entry.selectedIndex.coerceAtLeast(0),
            title = entry.title,
            summary = entry.summary,
            onSelectedIndexChange = entry.onSelect,
        )

        is SettingsSearchEntry.Link -> ArrowPreference(
            title = entry.title,
            summary = entry.summary,
            onClick = entry.onClick,
        )
    }
}

@Composable
private fun settingsSearchEntries(
    features: FeaturePreferences,
    updatesState: UpdatesUiState,
    installerState: InstallerSettingsUiState,
    installerSettingsViewModel: InstallerSettingsViewModel,
    showAppComments: Boolean,
    stripAppNameSubtitle: Boolean,
    detectClipboardLinks: Boolean,
    exactSearch: Boolean,
    searchDiagnostics: Boolean,
    onOpenDiagnostics: () -> Unit,
    updatesViewModel: UpdatesViewModel,
    onNavigateTheme: () -> Unit,
    onNavigateDeviceProfile: () -> Unit,
    onNavigateInstaller: () -> Unit,
    onNavigateDownloadingApps: () -> Unit,
    onNavigateSavedPackages: () -> Unit,
    onNavigateUpdateHistory: () -> Unit,
    onNavigateIgnored: () -> Unit,
    onNavigateManualUpdate: () -> Unit,
    onNavigateAbout: () -> Unit,
    onOpenGithubMirror: () -> Unit,
): List<SettingsSearchEntry> = listOf(
    SettingsSearchEntry.Dropdown(
        stringResource(Res.string.fdroid_mirror),
        stringResource(Res.string.fdroid_mirror_summary),
        FdroidMirror.entries.map { fdroidMirrorLabel(it) },
        features.fdroidMirror.ordinal,
        { updatesViewModel.setFdroidMirror(FdroidMirror.entries[it]) },
    ),
    SettingsSearchEntry.Link(stringResource(Res.string.search_diagnostics_view), stringResource(Res.string.search_diagnostics_view_summary), onOpenDiagnostics),
    SettingsSearchEntry.Switch(stringResource(Res.string.search_diagnostics), stringResource(Res.string.search_diagnostics_summary), searchDiagnostics, updatesViewModel::setSearchDiagnostics),
    SettingsSearchEntry.Link(stringResource(Res.string.github_release_mirror), stringResource(Res.string.github_release_mirror_summary), onOpenGithubMirror),
    SettingsSearchEntry.Link(stringResource(Res.string.theme), stringResource(Res.string.theme_summary), onNavigateTheme),
    SettingsSearchEntry.Link(stringResource(Res.string.device_profile), stringResource(Res.string.device_profile_summary), onNavigateDeviceProfile),
    SettingsSearchEntry.Link(stringResource(Res.string.installer_section), stringResource(Res.string.installer_section_summary), onNavigateInstaller),
    SettingsSearchEntry.Link(stringResource(Res.string.downloading_apps), stringResource(Res.string.downloading_apps_summary), onNavigateDownloadingApps),
    SettingsSearchEntry.Link(stringResource(Res.string.saved_packages), stringResource(Res.string.saved_packages_summary), onNavigateSavedPackages),
    SettingsSearchEntry.Link(stringResource(Res.string.update_history), stringResource(Res.string.update_history_summary), onNavigateUpdateHistory),
    SettingsSearchEntry.Link(stringResource(Res.string.ignored_apps), stringResource(Res.string.ignored_apps_summary), onNavigateIgnored),
    SettingsSearchEntry.Link(stringResource(Res.string.manual_update), stringResource(Res.string.manual_update_summary), onNavigateManualUpdate),
    SettingsSearchEntry.Link(stringResource(Res.string.about), stringResource(Res.string.about_summary), onNavigateAbout),
    SettingsSearchEntry.Switch(
        stringResource(Res.string.recommendation_updates),
        stringResource(Res.string.recommendation_updates_summary),
        features.showRecommendationUpdates,
        updatesViewModel::setShowRecommendationUpdates,
    ),
    SettingsSearchEntry.Switch(
        stringResource(Res.string.clipboard_link_detect),
        stringResource(Res.string.clipboard_link_detect_summary),
        detectClipboardLinks,
        updatesViewModel::setDetectClipboardLinks,
    ),
    SettingsSearchEntry.Switch(
        stringResource(Res.string.exact_search),
        stringResource(Res.string.exact_search_summary),
        exactSearch,
        updatesViewModel::setExactSearch,
    ),
    SettingsSearchEntry.Switch(
        stringResource(Res.string.show_app_comments),
        stringResource(Res.string.show_app_comments_summary),
        showAppComments,
        updatesViewModel::setShowAppComments,
    ),
    SettingsSearchEntry.Switch(
        stringResource(Res.string.only_unmetered_downloads),
        stringResource(Res.string.only_unmetered_downloads_summary),
        features.onlyUnmeteredDownloads,
        updatesViewModel::setOnlyUnmeteredDownloads,
    ),
    SettingsSearchEntry.Switch(
        stringResource(Res.string.aggregate_updates),
        stringResource(Res.string.aggregate_updates_summary),
        features.aggregateUpdates,
        updatesViewModel::setAggregateUpdates,
    ),
    SettingsSearchEntry.Switch(
        stringResource(Res.string.show_system_apps),
        stringResource(Res.string.show_system_apps_summary),
        updatesState.showSystemUpdates,
        updatesViewModel::setShowSystemUpdates,
    ),
    SettingsSearchEntry.Switch(
        stringResource(Res.string.strip_name_subtitle),
        stringResource(Res.string.strip_name_subtitle_summary),
        stripAppNameSubtitle,
        updatesViewModel::setStripAppNameSubtitle,
    ),
    SettingsSearchEntry.Dropdown(
        stringResource(Res.string.recommendation_source),
        stringResource(Res.string.recommendation_source_summary),
        RecommendationSources.map { appSourceLabel(it) },
        RecommendationSources.indexOf(features.recommendationSource),
        { updatesViewModel.setRecommendationSource(RecommendationSources[it]) },
    ),
) + (if (installerState.parallelDownloadSupported) {
    listOf(SettingsSearchEntry.Switch(
        stringResource(Res.string.parallel_download),
        stringResource(Res.string.parallel_download_summary),
        installerState.parallelDownloadEnabled,
        installerSettingsViewModel::setParallelDownloadEnabled,
    )) + if (installerState.parallelDownloadEnabled) {
        val choices = (2..8).toList()
        listOf(SettingsSearchEntry.Dropdown(
            stringResource(Res.string.parallel_download_connections),
            stringResource(Res.string.parallel_download_connections_summary),
            choices.map(Int::toString),
            choices.indexOf(installerState.parallelDownloadConnections),
            { installerSettingsViewModel.setParallelDownloadConnections(choices[it]) },
        ))
    } else emptyList()
} else emptyList()) + (if (installerState.downloadConcurrencySupported) {
    val choices = (1..8).toList()
    listOf(SettingsSearchEntry.Dropdown(
        stringResource(Res.string.download_concurrency),
        stringResource(Res.string.download_concurrency_summary),
        choices.map(Int::toString),
        choices.indexOf(installerState.downloadConcurrency).coerceAtLeast(0),
        { installerSettingsViewModel.setDownloadConcurrency(choices[it]) },
    ))
} else emptyList()) + if (features.aggregateUpdates) {
    val choices = (UpdateCheckTimeoutChoices + features.aggregateSourceTimeoutSeconds).distinct().sorted()
    listOf(SettingsSearchEntry.Dropdown(
        stringResource(Res.string.update_check_timeout),
        stringResource(Res.string.update_check_timeout_summary),
        choices.map { stringResource(Res.string.update_check_timeout_seconds, it) },
        choices.indexOf(features.aggregateSourceTimeoutSeconds),
        { updatesViewModel.setAggregateSourceTimeoutSeconds(choices[it]) },
    ))
} else emptyList()

private val UpdateCheckTimeoutChoices = listOf(15, 30, 60, 90, 120, 180, 300)

private val SettingsCategory.labelRes: StringResource
    get() = when (this) {
        SettingsCategory.SOURCES -> Res.string.settings_sources_content
        SettingsCategory.UPDATES -> Res.string.nav_updates
        SettingsCategory.DOWNLOADS -> Res.string.settings_downloads_install
        SettingsCategory.APPEARANCE -> Res.string.settings_appearance_interaction
        SettingsCategory.DATA -> Res.string.settings_data_about
    }

private fun LazyListScope.settingsRows(rows: List<SettingsRow>) {
    itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
        CardSegmentContainer(isFirst = index == 0, isLast = index == rows.lastIndex) { row.content() }
    }
}

/** 隐藏首页时选择一个仍可见的首页，避免设置值与实际启动页不一致。 */
internal fun resolveVisibleHome(
    homePage: HomePage,
    hidden: Set<MainTabId>,
    appManagementSupported: Boolean,
): Pair<HomePage, Set<MainTabId>> {
    val candidates = listOfNotNull(
        HomePage.RECOMMENDATIONS to MainTabId.RECOMMENDATIONS,
        (HomePage.UPDATES to MainTabId.UPDATES).takeIf { appManagementSupported },
        HomePage.SEARCH to MainTabId.SEARCH,
        HomePage.DOWNLOADS to MainTabId.DOWNLOADS,
    )
    if (candidates.any { it.first == homePage && it.second !in hidden }) return homePage to hidden
    val replacement = candidates.firstOrNull { it.second !in hidden }
    return (replacement?.first ?: HomePage.RECOMMENDATIONS) to hidden
}

private val HomePage.labelRes
    get() = when (this) {
        HomePage.UPDATES -> Res.string.nav_updates
        HomePage.SEARCH -> Res.string.nav_search
        HomePage.RECOMMENDATIONS -> Res.string.nav_recommendations
        HomePage.DOWNLOADS -> Res.string.nav_downloads
    }
