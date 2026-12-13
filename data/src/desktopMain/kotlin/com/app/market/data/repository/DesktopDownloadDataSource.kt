package com.app.market.data.repository

import com.app.market.data.download.DownloadConcurrencyGate
import com.app.market.data.download.measureTransfer
import com.app.market.data.download.PlatformDownloadDataSource
import com.app.market.data.platform.withProxySource
import com.app.market.domain.repository.InstallerPreferencesRepository
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPhase
import com.app.market.domain.model.download.DownloadState
import com.app.market.domain.model.download.DownloadTaskKey
import com.app.market.domain.model.download.taskKey
import com.app.market.domain.model.install.DeltaFallback
import com.app.market.domain.model.install.InstallUserAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.nio.file.Path

internal class DesktopDownloadDataSource(
    private val downloader: DesktopPackageDownloader,
    private val scope: CoroutineScope,
    private val preferences: InstallerPreferencesRepository,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val download: suspend (DownloadMeta, (Long, Long) -> Unit) -> Path = downloader::download,
    private val discardStaging: (String) -> Unit = downloader::discardStaging,
    private val showDirectory: (Path) -> Unit = ::openDirectory,
    private val discardTaskStaging: (DownloadTaskKey) -> Unit = downloader::discardStaging,
) : PlatformDownloadDataSource {
    private val mutableStates = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    override val states: StateFlow<Map<String, DownloadState>> = mutableStates.asStateFlow()
    private val mutableTaskStates = MutableStateFlow<Map<DownloadTaskKey, DownloadState>>(emptyMap())
    override val taskStates: StateFlow<Map<DownloadTaskKey, DownloadState>> = mutableTaskStates.asStateFlow()

    private val mutableInstalledPackages = MutableSharedFlow<String>()
    override val installedPackages: SharedFlow<String> = mutableInstalledPackages.asSharedFlow()
    override val deltaFallbacks: SharedFlow<DeltaFallback> = MutableSharedFlow<DeltaFallback>().asSharedFlow()

    override val pendingUserAction: StateFlow<InstallUserAction?> = MutableStateFlow(null)
    private val jobsLock = Any()
    private val activeJobs = mutableMapOf<DownloadTaskKey, Job>()
    private val unfinishedJobs = mutableMapOf<DownloadTaskKey, MutableSet<Job>>()
    private val pendingCleanup = mutableMapOf<String, Any>()
    private val pendingTaskCleanup = mutableMapOf<DownloadTaskKey, Any>()
    private val downloadSlots = DownloadConcurrencyGate(preferences.downloadConcurrency(), scope)

    override fun start(meta: DownloadMeta, installAfterDownload: Boolean) {
        val packageName = meta.packageName
        val taskKey = meta.taskKey
        val initialState = DownloadState(
            appId = meta.appId,
            packageName = packageName,
            displayName = meta.displayName,
            progress = initialProgress(meta),
            phase = DownloadPhase.QUEUED,
            versionName = meta.versionName,
            versionCode = meta.versionCode,
            source = meta.source,
        )
        synchronized(jobsLock) {
            pendingCleanup.remove(packageName)
            pendingTaskCleanup.remove(taskKey)
            val previousJobs = unfinishedJobs[taskKey]?.toList().orEmpty()
            val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
                val currentJob = coroutineContext.job
                var acquired = false
                try {
                    // 即使中间的接管任务已取消，也要等待所有尚未退出的旧任务。
                    previousJobs.forEach { it.join() }
                    downloadSlots.acquire()
                    acquired = true
                    coroutineContext.ensureActive()
                    updateIfActive(taskKey, currentJob) {
                        it.copy(phase = DownloadPhase.DOWNLOADING, errorMessage = "")
                    }
                    var lastProgress = initialState.progress
                    val directory = withProxySource(meta.source) { measureTransfer(publish = { speed ->
                        if (mutableTaskStates.value[taskKey]?.bytesPerSecond != speed) {
                            updateIfActive(taskKey, currentJob) { it.copy(bytesPerSecond = speed) }
                        }
                    }) { meter ->
                        download(meta) { completed, total ->
                            meter.observe(completed)
                            val progress = total.takeIf { it > 0L }
                                ?.let { ((completed.coerceAtMost(it) * 100L) / it).toInt() }
                            if (progress != lastProgress) {
                                lastProgress = progress
                                updateIfActive(taskKey, currentJob) { state ->
                                    state.copy(progress = progress, phase = DownloadPhase.DOWNLOADING)
                                }
                            }
                        }
                    } }
                    coroutineContext.ensureActive()
                    updateIfActive(taskKey, currentJob) {
                        it.copy(progress = 100, phase = DownloadPhase.DOWNLOADED, errorMessage = "", bytesPerSecond = 0L)
                    }
                    val stillActive = synchronized(jobsLock) { activeJobs[taskKey] === currentJob }
                    if (stillActive) showDirectory(directory)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    updateIfActive(taskKey, currentJob) {
                        it.copy(
                            phase = DownloadPhase.FAILED,
                            bytesPerSecond = 0L,
                            errorMessage = error.message ?: "Download failed",
                        )
                    }
                } finally {
                    if (acquired) downloadSlots.release()
                }
            }
            activeJobs[taskKey] = job
            unfinishedJobs.getOrPut(taskKey) { mutableSetOf() }.add(job)
            publishState(initialState)
            job.invokeOnCompletion { cause ->
                synchronized(jobsLock) {
                    if (cause is CancellationException) {
                        updateIfActive(taskKey, job) { it.copy(phase = DownloadPhase.PAUSED, errorMessage = "", bytesPerSecond = 0L) }
                    }
                    if (activeJobs[taskKey] === job) activeJobs.remove(taskKey)
                    unfinishedJobs[taskKey]?.let { jobs ->
                        jobs.remove(job)
                        if (jobs.isEmpty()) unfinishedJobs.remove(taskKey)
                    }
                }
            }
            previousJobs.forEach(Job::cancel)
            job.start()
        }
    }

    override fun install(packageName: String) = Unit
    override fun install(key: DownloadTaskKey, savedPackageId: String) = Unit

    override fun cancel(packageName: String) {
        synchronized(jobsLock) {
            val currentKey = mutableStates.value[packageName]?.taskKey
            val job = currentKey?.let(activeJobs::get)
                ?: activeJobs.entries.firstOrNull { it.key.packageName == packageName }?.value
            job?.cancel()
        }
    }

    override fun cancel(packageName: String, versionCode: Long) {
        synchronized(jobsLock) { activeJobs[DownloadTaskKey(packageName, versionCode)]?.cancel() }
    }

    override fun clear(packageName: String) {
        val cleanupToken = Any()
        val jobs = synchronized(jobsLock) {
            pendingCleanup[packageName] = cleanupToken
            val pending = unfinishedJobs.filterKeys { it.packageName == packageName }.values.flatten()
            activeJobs.keys.removeAll { it.packageName == packageName }
            mutableStates.update { it - packageName }
            mutableTaskStates.update { states -> states.filterKeys { it.packageName != packageName } }
            pending.forEach(Job::cancel)
            pending
        }
        scope.launch(dispatcher) {
            jobs.forEach { it.join() }
            // 判定和删除必须与新任务注册互斥，避免删除接管者的暂存文件。
            synchronized(jobsLock) {
                if (pendingCleanup[packageName] === cleanupToken &&
                    unfinishedJobs.keys.none { it.packageName == packageName }
                ) {
                    pendingCleanup.remove(packageName)
                    discardStaging(packageName)
                }
            }
        }
    }

    override fun clearTask(key: DownloadTaskKey) {
        val token = Any()
        val jobs = synchronized(jobsLock) {
            if (mutableTaskStates.value[key]?.isClearableTask != true) return
            pendingTaskCleanup[key] = token
            val pending = unfinishedJobs[key]?.toList().orEmpty()
            activeJobs.remove(key)
            mutableTaskStates.update { it - key }
            mutableStates.update { states ->
                if (states[key.packageName]?.taskKey != key) states else {
                    val replacement = mutableTaskStates.value.values.lastOrNull { it.packageName == key.packageName }
                    if (replacement == null) states - key.packageName else states + (key.packageName to replacement)
                }
            }
            pending.forEach(Job::cancel)
            pending
        }
        scope.launch(dispatcher) {
            jobs.forEach { it.join() }
            synchronized(jobsLock) {
                if (pendingTaskCleanup[key] === token && unfinishedJobs[key].isNullOrEmpty()) {
                    pendingTaskCleanup.remove(key)
                    // 文件名截断或替换可能产生碰撞；有其他任务共用目录时保留暂存。
                    if (mutableTaskStates.value.keys.none { it != key && sameStagingDirectory(it, key) }) {
                        discardTaskStaging(key)
                    }
                }
            }
        }
    }

    override fun consumePendingUserAction() = Unit

    private fun updateIfActive(
        taskKey: DownloadTaskKey,
        job: Job,
        transform: (DownloadState) -> DownloadState,
    ) = synchronized(jobsLock) {
        if (activeJobs[taskKey] !== job) return@synchronized
        var updatedState: DownloadState? = null
        mutableTaskStates.update { current ->
            val state = current[taskKey] ?: return@update current
            transform(state).also { updatedState = it }.let { current + (taskKey to it) }
        }
        val updated = updatedState ?: return@synchronized
        mutableStates.update { current ->
            val packageState = current[taskKey.packageName] ?: return@update current
            if (packageState.taskKey != taskKey) current
            else current + (taskKey.packageName to updated)
        }
    }

    private fun publishState(state: DownloadState) {
        mutableTaskStates.update { it + (state.taskKey to state) }
        mutableStates.update { it + (state.packageName to state) }
    }
}

private fun openDirectory(directory: Path) {
    runCatching {
        if (!Desktop.isDesktopSupported()) return
        val desktop = Desktop.getDesktop()
        if (desktop.isSupported(Desktop.Action.OPEN)) desktop.open(directory.toFile())
    }
}
