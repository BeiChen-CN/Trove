package com.app.market.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.exception.InstalledPackagesUnavailableException
import com.app.market.domain.model.installed.InstalledPackage
import com.app.market.domain.model.update.IgnoredUpdate
import com.app.market.platform.UiPlatform
import com.app.market.resources.Res
import com.app.market.resources.cancel
import com.app.market.resources.confirm
import com.app.market.resources.go_to_settings
import com.app.market.resources.ignored_add
import com.app.market.resources.ignored_add_failed
import com.app.market.resources.ignored_installed_load_failed
import com.app.market.resources.no_results
import com.app.market.resources.retry
import com.app.market.resources.search_hint
import com.app.market.resources.ignored_apps
import com.app.market.resources.ignored_once
import com.app.market.resources.ignored_permanent
import com.app.market.resources.no_ignored
import com.app.market.resources.restore
import com.app.market.resources.system_app_tag
import com.app.market.ui.component.AppCard
import com.app.market.ui.component.AppDialog
import com.app.market.ui.component.AppCompactButton
import com.app.market.ui.component.AppIcon
import com.app.market.ui.component.AppTextButton
import com.app.market.ui.component.EmptyState
import com.app.market.ui.component.LoadingBox
import com.app.market.ui.component.CardSegmentContainer
import com.app.market.ui.component.MarketScaffold
import com.app.market.ui.component.PageVerticalPadding
import com.app.market.ui.component.SectionTitle
import com.app.market.ui.util.appDisplayName
import com.app.market.viewmodel.IgnoredAppsViewModel
import com.app.market.viewmodel.runCatchingCancellable
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Blocklist
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun IgnoredAppsScreen(
    viewModel: IgnoredAppsViewModel,
    onOpenDetail: (IgnoredUpdate) -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val uiPlatform = koinInject<UiPlatform>()
    var adding by remember { mutableStateOf(false) }
    val permanentTitle = stringResource(Res.string.ignored_permanent)
    val onceTitle = stringResource(Res.string.ignored_once)
    val emptyHint = stringResource(Res.string.no_ignored)
    val systemTag = stringResource(Res.string.system_app_tag)

    MarketScaffold(
        title = stringResource(Res.string.ignored_apps),
        onBack = onBack,
        actions = {
            if (uiPlatform.packageInstallationSupported) {
                AppTextButton(text = stringResource(Res.string.ignored_add), onClick = { adding = true })
            }
        },
    ) { innerPadding, backdropModifier, scrollBehavior ->
        val layoutDirection = LocalLayoutDirection.current
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .then(backdropModifier)
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                start = innerPadding.calculateStartPadding(layoutDirection),
                end = innerPadding.calculateEndPadding(layoutDirection),
                top = innerPadding.calculateTopPadding() + PageVerticalPadding,
                bottom = innerPadding.calculateBottomPadding() + PageVerticalPadding,
            ),
        ) {
            ignoredSection(
                title = permanentTitle,
                entries = state.permanent,
                emptyHint = emptyHint,
                systemTag = systemTag,
                isFirst = true,
                onOpenDetail = onOpenDetail,
                onRestore = { viewModel.removePermanent(it.packageName) },
            )
            ignoredSection(
                title = onceTitle,
                entries = state.once,
                emptyHint = emptyHint,
                systemTag = systemTag,
                onOpenDetail = onOpenDetail,
                onRestore = { viewModel.removeOnce(it.packageName) },
            )
        }
    }
    if (adding) {
        AddIgnoredAppDialog(viewModel, state.permanent, uiPlatform) { adding = false }
    }
}

@Composable
private fun AddIgnoredAppDialog(
    viewModel: IgnoredAppsViewModel,
    permanent: List<IgnoredUpdate>,
    uiPlatform: UiPlatform,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<InstalledPackage?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<Result<List<InstalledPackage>>?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val saveError = stringResource(Res.string.ignored_add_failed)

    LaunchedEffect(attempt) {
        result = null
        result = runCatchingCancellable { viewModel.installedApps() }
    }
    val ignored = remember(permanent) { permanent.mapTo(HashSet()) { it.packageName } }
    val apps = remember(result, query, ignored) {
        val keyword = query.trim()
        result?.getOrNull().orEmpty().filter { app ->
            app.packageName !in ignored && (app.displayName.contains(keyword, ignoreCase = true) ||
                app.packageName.contains(keyword, ignoreCase = true))
        }
    }
    AppDialog(show = true, title = stringResource(Res.string.ignored_add), onDismissRequest = { if (!saving) onDismiss() }) {
        Column {
            TextField(
                value = query,
                onValueChange = { query = it; selected = null },
                label = stringResource(Res.string.search_hint),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            val error = result?.exceptionOrNull()
            when {
                result == null -> LoadingBox(Modifier.fillMaxWidth())
                error != null -> {
                    Text(stringResource(Res.string.ignored_installed_load_failed), Modifier.padding(12.dp))
                    if (error is InstalledPackagesUnavailableException) {
                        AppTextButton(text = stringResource(Res.string.go_to_settings), onClick = {
                            if (!uiPlatform.requestInstalledAppsPermission { granted -> if (granted) attempt++ }) {
                                uiPlatform.openAppSettings()
                            }
                        })
                    }
                    AppTextButton(text = stringResource(Res.string.retry), onClick = { attempt++ })
                }
                apps.isEmpty() -> Text(stringResource(Res.string.no_results), Modifier.padding(12.dp))
                else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).scrollEndHaptic().overScrollVertical()) {
                    items(apps, key = { it.packageName }) { app ->
                        RadioButtonPreference(
                            title = app.displayName.ifBlank { app.packageName },
                            summary = app.packageName.takeIf { app.displayName.isNotBlank() },
                            selected = selected?.packageName == app.packageName,
                            onClick = { if (!saving) selected = app },
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                AppTextButton(stringResource(Res.string.cancel), onDismiss, Modifier.weight(1f), enabled = !saving)
                AppTextButton(
                    text = stringResource(Res.string.confirm),
                    modifier = Modifier.weight(1f),
                    enabled = !saving && selected?.let { it in apps } == true,
                    onClick = {
                        val app = selected?.takeIf { !saving && it in apps } ?: return@AppTextButton
                        saving = true
                        scope.launch {
                            runCatchingCancellable { viewModel.addPermanent(app) }
                                .onSuccess { onDismiss() }
                                .onFailure { uiPlatform.showToast(saveError) }
                            saving = false
                        }
                    },
                )
            }
        }
    }
}

private fun LazyListScope.ignoredSection(
    title: String,
    entries: List<IgnoredUpdate>,
    emptyHint: String,
    systemTag: String,
    onOpenDetail: (IgnoredUpdate) -> Unit,
    onRestore: (IgnoredUpdate) -> Unit,
    isFirst: Boolean = false,
) {
    item(key = "title-$title") {
        SectionTitle(text = title, topPadding = if (isFirst) 0.dp else 20.dp)
    }
    if (entries.isEmpty()) {
        item(key = "card-$title") {
            AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                EmptyState(
                    text = emptyHint,
                    icon = MiuixIcons.Symbol.Blocklist,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }
    } else {
        itemsIndexed(entries, key = { _, entry -> "$title:${entry.packageName}" }) { index, entry ->
            CardSegmentContainer(
                isFirst = index == 0,
                isLast = index == entries.lastIndex,
                modifier = Modifier.animateItem(placementSpec = null),
            ) {
                IgnoredAppRow(
                    entry = entry,
                    systemTag = systemTag,
                    onOpenDetail = onOpenDetail,
                    onRestore = onRestore,
                )
            }
        }
    }
}

@Composable
private fun IgnoredAppRow(
    entry: IgnoredUpdate,
    systemTag: String,
    onOpenDetail: (IgnoredUpdate) -> Unit,
    onRestore: (IgnoredUpdate) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onOpenDetail(entry) }
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(
            url = entry.icon,
            contentDescription = appDisplayName(entry.displayName, entry.source),
            size = 48.dp,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = appDisplayName(entry.displayName, entry.source),
                style = MiuixTheme.textStyles.headline1,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (entry.isSystemApp) systemTag else entry.packageName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        AppCompactButton(
            text = stringResource(Res.string.restore),
            onClick = { onRestore(entry) },
            modifier = Modifier.width(70.dp),
        )
    }
}
