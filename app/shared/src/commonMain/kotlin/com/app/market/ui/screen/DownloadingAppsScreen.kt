package com.app.market.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.model.download.DownloadPhase
import com.app.market.domain.model.download.DownloadState
import com.app.market.domain.model.download.DownloadTaskKey
import com.app.market.domain.model.download.taskKey
import com.app.market.resources.Res
import com.app.market.resources.cancel
import com.app.market.resources.waiting_unmetered
import com.app.market.resources.download
import com.app.market.resources.download_failed
import com.app.market.resources.download_finished
import com.app.market.resources.download_group_active
import com.app.market.resources.download_group_finished
import com.app.market.resources.download_paused
import com.app.market.resources.finalizing
import com.app.market.resources.download_ready
import com.app.market.resources.downloading_apps
import com.app.market.resources.downloading_apps_empty
import com.app.market.resources.download_pause_all
import com.app.market.resources.download_resume_all
import com.app.market.resources.download_cancel_all
import com.app.market.resources.downloading_short
import com.app.market.resources.installing_short
import com.app.market.resources.waiting_install_confirmation
import com.app.market.resources.source_version_build
import com.app.market.resources.manual_update_version_code
import com.app.market.ui.component.AppActionButton
import com.app.market.ui.component.AppIcon
import com.app.market.ui.component.AppTextButton
import com.app.market.ui.component.CardSegmentContainer
import com.app.market.ui.component.MainTabScaffold
import com.app.market.ui.component.MarketScaffold
import com.app.market.ui.component.PageVerticalPadding
import com.app.market.ui.component.SectionTitle
import com.app.market.ui.model.AppActionKind
import com.app.market.ui.util.appDisplayName
import com.app.market.viewmodel.DownloadingAppsViewModel
import com.app.market.viewmodel.clearableTasks
import com.app.market.viewmodel.canInstallTask
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun DownloadingAppsScreen(
    viewModel: DownloadingAppsViewModel,
    onOpenDetail: (DownloadState) -> Unit,
    onBack: () -> Unit,
) {
    MarketScaffold(
        title = stringResource(Res.string.downloading_apps),
        onBack = onBack,
    ) { innerPadding, backdropModifier, scrollBehavior ->
        DownloadingAppsContent(
            viewModel = viewModel,
            onOpenDetail = onOpenDetail,
            modifier = Modifier.fillMaxSize().then(backdropModifier).scrollEndHaptic()
                .overScrollVertical().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + PageVerticalPadding,
                bottom = innerPadding.calculateBottomPadding() + PageVerticalPadding,
            ),
        )
    }
}

@Composable
fun DownloadingAppsTab(
    viewModel: DownloadingAppsViewModel,
    bottomPadding: Dp,
    onOpenDetail: (DownloadState) -> Unit,
) {
    MainTabScaffold(title = stringResource(Res.string.downloading_apps)) { topPadding, backdropModifier, scrollBehavior ->
        DownloadingAppsContent(
            viewModel = viewModel,
            onOpenDetail = onOpenDetail,
            modifier = Modifier.fillMaxSize().then(backdropModifier).scrollEndHaptic()
                .overScrollVertical().nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                top = topPadding + PageVerticalPadding,
                bottom = bottomPadding + PageVerticalPadding,
            ),
        )
    }
}

@Composable
private fun DownloadingAppsContent(
    viewModel: DownloadingAppsViewModel,
    onOpenDetail: (DownloadState) -> Unit,
    modifier: Modifier,
    contentPadding: PaddingValues,
) {
    val tasks by viewModel.taskStates.collectAsStateWithLifecycle()
    val resumingTasks by viewModel.resumingTasks.collectAsStateWithLifecycle()
    val entries = remember(tasks) {
        tasks.values.sortedWith(compareBy(DownloadState::displayName, DownloadState::packageName, DownloadState::versionCode))
    }
    val (activeEntries, finishedEntries) = remember(entries) {
        entries.partition { it.phase != DownloadPhase.DOWNLOADED && it.phase != DownloadPhase.FAILED }
    }
    val downloadText = stringResource(Res.string.download)
    val activeTitle = stringResource(Res.string.download_group_active)
    val finishedTitle = stringResource(Res.string.download_group_finished)

    LazyColumn(modifier = modifier, contentPadding = contentPadding) {
        if (entries.isEmpty()) {
            item(key = "empty") {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 120.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(Res.string.downloading_apps_empty),
                        style = MiuixTheme.textStyles.main,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        } else {
            item(key = "batch_actions") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppTextButton(
                        text = stringResource(Res.string.download_pause_all),
                        onClick = viewModel::pauseAll,
                        enabled = resumingTasks.isNotEmpty() || tasks.values.any {
                            it.phase == DownloadPhase.QUEUED || it.phase == DownloadPhase.DOWNLOADING ||
                                it.phase == DownloadPhase.FINALIZING
                        },
                        modifier = Modifier.weight(1f),
                        minWidth = 0.dp,
                    )
                    AppTextButton(
                        text = stringResource(Res.string.download_resume_all),
                        onClick = viewModel::resumeAll,
                        enabled = tasks.any { (key, state) ->
                            state.phase == DownloadPhase.PAUSED && key !in resumingTasks
                        },
                        modifier = Modifier.weight(1f),
                        minWidth = 0.dp,
                    )
                    AppTextButton(
                        text = stringResource(Res.string.download_cancel_all),
                        onClick = viewModel::cancelAll,
                        enabled = clearableTasks(tasks).isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        minWidth = 0.dp,
                    )
                }
            }
            downloadGroup(
                keyPrefix = "active",
                title = activeTitle,
                entries = activeEntries,
                downloadText = downloadText,
                viewModel = viewModel,
                tasks = tasks,
                onOpenDetail = onOpenDetail,
            )
            downloadGroup(
                keyPrefix = "finished",
                title = finishedTitle,
                entries = finishedEntries,
                downloadText = downloadText,
                viewModel = viewModel,
                tasks = tasks,
                onOpenDetail = onOpenDetail,
            )
        }
    }
}

private fun LazyListScope.downloadGroup(
    keyPrefix: String,
    title: String,
    entries: List<DownloadState>,
    downloadText: String,
    viewModel: DownloadingAppsViewModel,
    tasks: Map<DownloadTaskKey, DownloadState>,
    onOpenDetail: (DownloadState) -> Unit,
) {
    if (entries.isEmpty()) return
    item(key = "$keyPrefix-title") { SectionTitle(text = title) }
    itemsIndexed(entries, key = { _, state ->
        // 任务跨组移动时 key 变化，条目按新组重建；组内排序稳定时保持动画
        "$keyPrefix:${state.taskKey.let { "${it.packageName.length}:${it.packageName}:${it.versionCode}" }}"
    }) { index, state ->
        CardSegmentContainer(
            isFirst = index == 0,
            isLast = index == entries.lastIndex,
            modifier = Modifier.animateItem(placementSpec = null),
        ) {
            DownloadingAppRow(
                state = state,
                actionText = downloadText,
                onOpenDetail = { onOpenDetail(state) },
                onResume = { viewModel.resume(state) },
                canInstall = canInstallTask(state, tasks[state.taskKey]),
                onInstallDownloaded = { viewModel.installDownloaded(state) },
                onPause = { viewModel.pause(state.taskKey) },
                onCancel = { viewModel.cancel(state.taskKey) },
            )
        }
    }
}

@Composable
private fun DownloadingAppRow(
    state: DownloadState,
    actionText: String,
    onOpenDetail: () -> Unit,
    onResume: () -> Unit,
    canInstall: Boolean,
    onInstallDownloaded: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDetail)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(
            url = state.icon,
            contentDescription = appDisplayName(state.displayName, state.source),
            size = 48.dp,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = appDisplayName(state.displayName, state.source),
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MiuixTheme.textStyles.headline1.copy(fontWeight = FontWeight.Medium),
            )
            Text(
                text = if (state.versionName.isBlank()) {
                    "${stringResource(Res.string.manual_update_version_code)} ${state.versionCode}"
                } else {
                    stringResource(Res.string.source_version_build, state.versionName, state.versionCode)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = statusText(state),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            val progress = state.progress?.coerceIn(0, 100)?.div(100f)
            if (state.phase == DownloadPhase.DOWNLOADING || state.phase == DownloadPhase.FINALIZING ||
                (state.isPaused && progress != null)
            ) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    progress = progress,
                    height = 4.dp,
                )
            }
        }
        AppActionButton(
            packageName = state.packageName,
            actionText = actionText,
            actionKind = AppActionKind.INSTALL,
            downloadState = state,
            enabled = !state.isComplete || canInstall,
            onAction = onResume,
            onResumeDownload = onResume,
            onInstallDownloaded = { onInstallDownloaded() },
            onCancel = { onPause() },
            minHeight = 34.dp,
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            modifier = Modifier.width(70.dp),
        )
        if (state.isClearableTask) {
            AppTextButton(
                text = stringResource(Res.string.cancel),
                onClick = onCancel,
                minHeight = 34.dp,
                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun statusText(state: DownloadState): String = when (state.phase) {
    DownloadPhase.QUEUED -> stringResource(Res.string.downloading_short)
    DownloadPhase.DOWNLOADING -> state.progress?.let { "$it%" }
        ?: stringResource(Res.string.downloading_short)

    DownloadPhase.PAUSED -> if (state.waitingForUnmetered) stringResource(Res.string.waiting_unmetered) else state.progress
        ?.let { "${stringResource(Res.string.download_paused)} · $it%" }
        ?: stringResource(Res.string.download_paused)

    DownloadPhase.FINALIZING -> stringResource(Res.string.finalizing)
    DownloadPhase.INSTALLING -> stringResource(Res.string.installing_short)
    DownloadPhase.AWAITING_USER_ACTION -> stringResource(Res.string.waiting_install_confirmation)
    DownloadPhase.DOWNLOADED -> if (state.isComplete) {
        stringResource(Res.string.download_ready)
    } else {
        stringResource(Res.string.download_finished)
    }

    DownloadPhase.FAILED -> state.errorMessage.ifBlank { stringResource(Res.string.download_failed) }
}
