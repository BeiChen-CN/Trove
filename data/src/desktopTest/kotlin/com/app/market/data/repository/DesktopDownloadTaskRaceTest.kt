package com.app.market.data.repository

import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.download.DownloadPhase
import com.app.market.domain.model.download.taskKey
import com.app.market.domain.repository.InstallerPreferencesRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.lang.reflect.Proxy
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopDownloadTaskRaceTest {
    private val meta = DownloadMeta(
        appId = 1L, packageName = "example.app", displayName = "Example",
        versionName = "1", versionCode = 1L, url = "https://example.com/app.apk", size = 10L,
    )

    private fun TestScope.source(
        client: HttpClient,
        download: suspend (DownloadMeta, (Long, Long) -> Unit) -> Path,
        discard: (String) -> Unit = {},
        limit: MutableStateFlow<Int> = MutableStateFlow(1),
        discardTask: (com.app.market.domain.model.download.DownloadTaskKey) -> Unit = {},
    ): DesktopDownloadDataSource {
        val preferences = Proxy.newProxyInstance(
            InstallerPreferencesRepository::class.java.classLoader,
            arrayOf(InstallerPreferencesRepository::class.java),
        ) { _, method, _ ->
            if (method.name == "downloadConcurrency") limit else error("Unexpected ${method.name}")
        } as InstallerPreferencesRepository
        return DesktopDownloadDataSource(
            DesktopPackageDownloader(client), backgroundScope, preferences,
            StandardTestDispatcher(testScheduler), download, discard, {}, discardTask,
        )
    }

    @Test
    fun queueShowsTransferProgressAndRetainsItWhenPaused() = runTest {
        val client = HttpClient(CIO)
        try {
            val source = source(client, { _, progress ->
                progress(4L, 10L)
                awaitCancellation()
            })
            source.start(meta, false)
            runCurrent()
            assertEquals(DownloadPhase.DOWNLOADING, source.taskStates.value.getValue(meta.taskKey).phase)
            assertEquals(40, source.taskStates.value.getValue(meta.taskKey).progress)
            source.cancel(meta.packageName, meta.versionCode)
            runCurrent()
            assertEquals(DownloadPhase.PAUSED, source.taskStates.value.getValue(meta.taskKey).phase)
            assertEquals(40, source.taskStates.value.getValue(meta.taskKey).progress)
        } finally { client.close() }
    }

    @Test
    fun immediatePauseAndClearSeeRegisteredTasks() = runTest {
        val client = HttpClient(CIO)
        try {
            var calls = 0
            var discards = 0
            val source = source(client, { _, _ -> calls++; awaitCancellation() }, { discards++ })
            source.start(meta, false)
            source.cancel(meta.packageName, meta.versionCode)
            runCurrent()
            assertEquals(DownloadPhase.PAUSED, source.taskStates.value[meta.taskKey]?.phase)
            assertEquals(0, calls)
            source.start(meta, false)
            source.clear(meta.packageName)
            runCurrent()
            assertTrue(source.taskStates.value.isEmpty())
            assertTrue(source.states.value.isEmpty())
            assertEquals(0, calls)
            assertEquals(1, discards)
        } finally { client.close() }
    }

    @Test
    fun repeatedTakeoverWaitsForOriginalWriter() = runTest {
        val client = HttpClient(CIO)
        try {
            val releaseOld = CompletableDeferred<Unit>()
            var calls = 0
            val source = source(client, { _, _ ->
                calls++
                if (calls == 1) {
                    try { awaitCancellation() } finally { withContext(NonCancellable) { releaseOld.await() } }
                }
                awaitCancellation()
            })
            source.start(meta, false)
            runCurrent()
            assertEquals(1, calls)
            source.start(meta, false)
            source.start(meta, false)
            runCurrent()
            assertEquals(1, calls)
            assertEquals(DownloadPhase.QUEUED, source.taskStates.value[meta.taskKey]?.phase)
            releaseOld.complete(Unit)
            runCurrent()
            assertEquals(2, calls)
            assertEquals(DownloadPhase.DOWNLOADING, source.taskStates.value[meta.taskKey]?.phase)
        } finally { client.close() }
    }

    @Test
    fun clearThenRestartAndPauseDoesNotDeleteNewStaging() = runTest {
        val client = HttpClient(CIO)
        try {
            val releaseOld = CompletableDeferred<Unit>()
            var calls = 0
            var discards = 0
            val source = source(client, { _, _ ->
                calls++
                if (calls == 1) {
                    try { awaitCancellation() } finally { withContext(NonCancellable) { releaseOld.await() } }
                }
                awaitCancellation()
            }, { discards++ })
            source.start(meta, false)
            runCurrent()
            source.clear(meta.packageName)
            source.start(meta, false)
            source.cancel(meta.packageName)
            runCurrent()
            releaseOld.complete(Unit)
            runCurrent()
            assertEquals(0, discards)
            assertEquals(DownloadPhase.PAUSED, source.taskStates.value[meta.taskKey]?.phase)
        } finally { client.close() }
    }

    @Test
    fun taskClearPreservesOtherVersionsAndCompletedDownload() = runTest {
        val client = HttpClient(CIO)
        try {
            val discarded = mutableListOf<com.app.market.domain.model.download.DownloadTaskKey>()
            val completed = meta.copy(versionCode = 2L)
            val source = source(client, { item, _ ->
                if (item.versionCode == 2L) Path.of(".") else awaitCancellation()
            }, limit = MutableStateFlow(2), discardTask = { discarded.add(it) })
            source.start(meta, false)
            source.start(completed, false)
            runCurrent()
            assertEquals(DownloadPhase.DOWNLOADED, source.taskStates.value[completed.taskKey]?.phase)
            source.clearTask(completed.taskKey)
            source.clearTask(meta.taskKey)
            runCurrent()
            assertEquals(listOf(meta.taskKey), discarded)
            assertFalse(meta.taskKey in source.taskStates.value)
            assertEquals(DownloadPhase.DOWNLOADED, source.taskStates.value[completed.taskKey]?.phase)
            assertEquals(completed.taskKey, source.states.value[meta.packageName]?.taskKey)
        } finally { client.close() }
    }

    @Test
    fun taskClearThenRestartDoesNotDiscardNewStaging() = runTest {
        val client = HttpClient(CIO)
        try {
            val release = CompletableDeferred<Unit>()
            val discarded = mutableListOf<com.app.market.domain.model.download.DownloadTaskKey>()
            var calls = 0
            val source = source(client, { _, _ ->
                calls++
                if (calls == 1) {
                    try { awaitCancellation() } finally { withContext(NonCancellable) { release.await() } }
                }
                awaitCancellation()
            }, discardTask = { discarded.add(it) })
            source.start(meta, false)
            runCurrent()
            source.clearTask(meta.taskKey)
            source.start(meta, false)
            runCurrent()
            release.complete(Unit)
            runCurrent()
            assertTrue(discarded.isEmpty())
            assertEquals(DownloadPhase.DOWNLOADING, source.taskStates.value[meta.taskKey]?.phase)
        } finally { client.close() }
    }

    @Test
    fun pausedQueuedTaskDoesNotConsumeDynamicallyRaisedLimit() = runTest {
        val client = HttpClient(CIO)
        try {
            val limit = MutableStateFlow(1)
            val started = mutableListOf<String>()
            val source = source(client, { item, _ -> started.add(item.packageName); awaitCancellation() }, limit = limit)
            val second = meta.copy(packageName = "example.second")
            val third = meta.copy(packageName = "example.third")
            source.start(meta, false)
            source.start(second, false)
            runCurrent()
            assertEquals(listOf(meta.packageName), started)
            source.cancel(second.packageName)
            runCurrent()
            assertEquals(DownloadPhase.PAUSED, source.taskStates.value[second.taskKey]?.phase)
            source.start(third, false)
            runCurrent()
            assertFalse(third.packageName in started)
            limit.value = 2
            runCurrent()
            assertTrue(third.packageName in started)
        } finally { client.close() }
    }
}
