package com.app.market.viewmodel

import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPhase
import com.app.market.domain.model.download.DownloadState
import com.app.market.domain.model.download.DownloadTaskKey
import com.app.market.domain.model.download.taskKey
import com.app.market.domain.model.install.DeltaFallback
import com.app.market.domain.model.install.InstallUserAction
import com.app.market.domain.repository.DownloadRepository
import com.app.market.domain.repository.MarketSourceRepository
import com.app.market.domain.repository.UpdatePreferencesRepository
import com.app.market.platform.UiPlatform
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadingAppsViewModelTest {
    @Test
    fun installUsesEachMatchingCompleteTaskAndSavedPackage() {
        val old = state(1, DownloadPhase.DOWNLOADED, "old")
        val current = state(2, DownloadPhase.DOWNLOADED, "new")
        assertTrue(canInstallTask(old, old))
        assertTrue(canInstallTask(current, current))
        assertFalse(canInstallTask(current, current.copy(savedPackageId = "other")))
        assertFalse(canInstallTask(current, null))
        assertFalse(canInstallTask(current, current.copy(phase = DownloadPhase.INSTALLING)))

        val downloads = RecordingTaskDownloads()
        val vm = viewModel(downloads)
        downloads.taskStates.value = mapOf(old.taskKey to old, current.taskKey to current)
        downloads.states.value = mapOf(current.packageName to current)
        vm.installDownloaded(old)
        vm.installDownloaded(current)
        assertEquals(listOf(old.taskKey to "old", current.taskKey to "new"), downloads.installed)
        downloads.taskStates.value = mapOf(old.taskKey to old, current.taskKey to current.copy(savedPackageId = "replacement"))
        vm.installDownloaded(current)
        assertEquals(2, downloads.installed.size)
    }

    @Test
    fun pauseAndBatchActionsKeepVersionsIndependent() {
        val one = state(1, DownloadPhase.DOWNLOADING)
        val two = state(2, DownloadPhase.QUEUED)
        val done = state(3, DownloadPhase.DOWNLOADED, "saved")
        val downloads = RecordingTaskDownloads()
        downloads.taskStates.value = listOf(one, two, done).associateBy { it.taskKey }
        val vm = viewModel(downloads)
        vm.pause(one.taskKey)
        assertEquals(listOf(one.taskKey), downloads.paused)
        vm.pauseAll()
        assertEquals(listOf(one.taskKey, one.taskKey, two.taskKey), downloads.paused)
        vm.cancelAll()
        assertEquals(setOf(one.taskKey, two.taskKey), downloads.cleared.toSet())
    }
}

private fun state(version: Long, phase: DownloadPhase, savedId: String? = null) = DownloadState(
    appId = 1, packageName = "example.app", displayName = "Example", progress = null,
    phase = phase, savedPackageId = savedId, versionCode = version,
)

private inline fun <reified T> unusedDependency(): T = Proxy.newProxyInstance(
    T::class.java.classLoader, arrayOf(T::class.java),
) { _, method, _ -> error("Unexpected dependency call: ${method.name}") } as T

private fun viewModel(downloads: DownloadRepository) = DownloadingAppsViewModel(
    unusedDependency<MarketSourceRepository>(), unusedDependency<UpdatePreferencesRepository>(),
    downloads, unusedDependency<UiPlatform>(),
)

private class RecordingTaskDownloads : DownloadRepository {
    override val states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    override val taskStates = MutableStateFlow<Map<DownloadTaskKey, DownloadState>>(emptyMap())
    override val installedPackages = MutableSharedFlow<String>()
    override val deltaFallbacks = MutableSharedFlow<DeltaFallback>()
    override val pendingUserAction = MutableStateFlow<InstallUserAction?>(null)
    val installed = mutableListOf<Pair<DownloadTaskKey, String>>()
    val paused = mutableListOf<DownloadTaskKey>()
    val cleared = mutableListOf<DownloadTaskKey>()
    override fun start(meta: DownloadMeta, installAfterDownload: Boolean) = Unit
    override fun install(packageName: String) = error("Package-wide install used")
    override fun install(key: DownloadTaskKey, savedPackageId: String) { installed += key to savedPackageId }
    override fun cancel(packageName: String) = error("Package-wide pause used")
    override fun cancel(packageName: String, versionCode: Long) { paused += DownloadTaskKey(packageName, versionCode) }
    override fun clear(packageName: String) = error("Package-wide clear used")
    override fun clearTask(key: DownloadTaskKey) { cleared += key }
    override fun consumePendingUserAction() = Unit
}
