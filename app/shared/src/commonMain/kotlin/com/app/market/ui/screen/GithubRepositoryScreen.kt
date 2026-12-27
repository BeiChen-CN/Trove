package com.app.market.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.market.domain.model.market.GithubRelease
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.resources.*
import com.app.market.ui.component.AppCard
import com.app.market.ui.component.AppDialog
import com.app.market.ui.component.AppTextButton
import com.app.market.ui.component.ContentTranslation
import com.app.market.ui.component.LoadingBox
import com.app.market.ui.component.MarketScaffold
import com.app.market.ui.component.PageVerticalPadding
import com.app.market.ui.component.SectionTitle
import com.app.market.ui.util.formatSize
import com.app.market.viewmodel.GithubRepositoryViewModel
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun GithubRepositoryScreen(
    app: MarketAppInfo,
    viewModel: GithubRepositoryViewModel,
    onBack: () -> Unit,
) {
    LaunchedEffect(app) { viewModel.load(app) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    var showReadme by rememberSaveable { mutableStateOf(true) }
    var chooseAssetFor by remember(app) { mutableStateOf<GithubRelease?>(null) }

    MarketScaffold(title = stringResource(Res.string.github_repository), onBack = onBack) { padding, backdrop, scroll ->
        val layoutDirection = LocalLayoutDirection.current
        LazyColumn(
            modifier = Modifier.fillMaxWidth().then(backdrop).scrollEndHaptic().overScrollVertical()
                .nestedScroll(scroll.nestedScrollConnection),
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(layoutDirection),
                end = padding.calculateEndPadding(layoutDirection),
                top = padding.calculateTopPadding() + PageVerticalPadding,
                bottom = padding.calculateBottomPadding() + PageVerticalPadding,
            ),
        ) {
            item("readme-heading") { SectionTitle(text = stringResource(Res.string.github_readme), topPadding = 0.dp) }
            item("readme") {
                RepositoryCard {
                    val readme = state.readme
                    if (state.readmeLoading && readme != null) Text(stringResource(Res.string.cached_page_refreshing))
                    if (state.readmeFailed) {
                        Text(stringResource(if (readme != null) Res.string.cached_page_offline else Res.string.github_content_failed))
                        AppTextButton(text = stringResource(Res.string.retry), onClick = { viewModel.loadReadme(app) })
                    }
                    when {
                        readme == null && state.readmeLoading -> LoadingBox(Modifier.fillMaxWidth().padding(16.dp))
                        readme == null -> if (!state.readmeFailed) Text(stringResource(Res.string.github_readme_empty))
                        else -> {
                            AppTextButton(
                                text = stringResource(if (showReadme) Res.string.github_readme_hide else Res.string.github_readme_show),
                                onClick = { showReadme = !showReadme },
                            )
                            if (showReadme && readme.markdown.isNotBlank()) {
                                ContentTranslation(readme.markdown) { text -> SelectionContainer { Text(text) } }
                            }
                            if (readme.htmlUrl.startsWith("https://github.com/")) {
                                AppTextButton(text = stringResource(Res.string.github_open_page), onClick = { uriHandler.openUri(readme.htmlUrl) })
                            }
                        }
                    }
                }
            }
            item("releases-heading") { SectionTitle(text = stringResource(Res.string.github_releases)) }
            items(state.releases, key = { it.id }) { release ->
                RepositoryCard {
                    Text(release.name.ifBlank { release.tagName }, style = MiuixTheme.textStyles.title4)
                    val date = release.publishedAt.substringBefore('T')
                    Text(listOf(release.tagName, date).filter(String::isNotBlank).joinToString(" · "), style = MiuixTheme.textStyles.body2)
                    if (release.prerelease) Text(stringResource(Res.string.github_release_prerelease))
                    if (release.notes.isNotBlank()) {
                        var expanded by rememberSaveable { mutableStateOf(false) }
                        AppTextButton(
                            text = stringResource(if (expanded) Res.string.github_release_notes_hide else Res.string.github_release_notes),
                            onClick = { expanded = !expanded },
                        )
                        if (expanded) {
                            ContentTranslation(release.notes) { text -> SelectionContainer { Text(text) } }
                        }
                    }
                    if (release.hasApk) {
                        AppTextButton(
                            text = stringResource(Res.string.github_release_download),
                            enabled = release.id !in state.pendingDownloads,
                            onClick = { viewModel.download(app, release) },
                        )
                    }
                    if (release.apkAssets.isNotEmpty()) {
                        AppTextButton(
                            text = stringResource(Res.string.github_choose_apk),
                            enabled = release.id !in state.pendingDownloads,
                            onClick = { chooseAssetFor = release },
                        )
                    }
                    if (release.id in state.failedDownloads) Text(stringResource(Res.string.github_release_download_failed))
                    if (release.htmlUrl.startsWith("https://github.com/")) {
                        AppTextButton(text = stringResource(Res.string.github_open_page), onClick = { uriHandler.openUri(release.htmlUrl) })
                    }
                }
            }
            item("release-page-status") {
                RepositoryCard {
                    if (state.releasesLoading) {
                        if (state.cachedReleasePages) Text(stringResource(Res.string.cached_page_refreshing))
                        else LoadingBox(Modifier.fillMaxWidth().padding(16.dp))
                    } else {
                        if (state.releasesFailed || state.cachedReleasePages) {
                            Text(stringResource(if (state.cachedReleasePages) Res.string.cached_page_offline else Res.string.github_content_failed))
                            AppTextButton(text = stringResource(Res.string.retry), onClick = { viewModel.retryReleases(app) })
                        }
                        if (state.nextReleasePage != null) {
                            AppTextButton(text = stringResource(Res.string.github_release_more), onClick = { viewModel.loadMore(app) })
                        } else if (!state.releasesFailed && !state.cachedReleasePages && state.releases.isEmpty()) {
                            Text(stringResource(Res.string.github_releases_empty))
                        }
                    }
                }
            }
        }
    }
    chooseAssetFor?.let { release ->
        AppDialog(show = true, title = stringResource(Res.string.github_choose_apk), onDismissRequest = { chooseAssetFor = null }) {
            Column {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).scrollEndHaptic().overScrollVertical()) {
                    items(release.apkAssets, key = { it.name }) { asset ->
                        ArrowPreference(title = asset.name, summary = formatSize(asset.size).takeIf(String::isNotBlank), onClick = {
                            chooseAssetFor = null
                            viewModel.download(app, release, asset.name)
                        })
                    }
                }
                AppTextButton(stringResource(Res.string.cancel), { chooseAssetFor = null }, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun RepositoryCard(content: @Composable () -> Unit) {
    AppCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) { content() }
    }
}
