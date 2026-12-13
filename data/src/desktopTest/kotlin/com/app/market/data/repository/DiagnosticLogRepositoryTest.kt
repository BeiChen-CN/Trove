package com.app.market.data.repository

import com.app.market.data.platform.DiagnosticEvents
import com.app.market.domain.repository.DiagnosticLogFileKiB
import com.app.market.domain.repository.DiagnosticLogRetentionDays
import com.app.market.domain.repository.DiagnosticLogTotalMiB
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticLogRepositoryTest {
    @Test
    fun recordingRequiresConsentAndOnlyWritesClassifiedEvents() = withDirectory { root ->
        val events = DiagnosticEvents()
        val repository = start(root, events)
        events.dispatch(false, "XiaomiHttp") { error("Message evaluated before consent") }
        assertFalse(root.exists())
        assertTrue(repository.setEnabled(true))
        events.dispatch(false, "XiaomiHttp") { "HTTP 403 https://example.org/test?token=private\nuser@example.org" }
        events.dispatch(false, "InstallTask") { "Task restore failed: Cookie: value\nAuthorization: Bearer abc" }
        events.dispatch(false, "https://example.org/private") { "HTTP 400" }
        assertTrue(repository.setEnabled(false))
        events.dispatch(false, "XiaomiHttp") { error("Message evaluated after opting out") }
        val text = root.logs().single().readText()
        assertEquals(listOf("Recording enabled", "XiaomiHttp HTTP 403", "InstallTask operation failed"),
            text.lineSequence().filter { it.isNotEmpty() }.map { it.substringAfter(' ') }.toList())
        assertEquals(text.encodeToByteArray().size.toLong(), repository.state.value.sizeBytes)
        assertTrue(repository.clear())
        assertTrue(root.logs().isEmpty())
    }

    @Test
    fun clearRejectsQueuedAndInFlightEventsButKeepsRecordingAfterRestart() = withDirectory { root ->
        val events = DiagnosticEvents()
        val first = CoroutineScope(StandardTestDispatcher(testScheduler))
        try {
            val repository = start(root, events, first)
            assertTrue(repository.setEnabled(true))
            val unrelated = File(root, "other.log").apply { writeText("unrelated") }
            val previous = assertNotNull(events.listener)
            repeat(200) { previous("XiaomiHttp", "HTTP 401") }
            assertTrue(repository.clear())
            previous("XiaomiHttp", "HTTP 401")
            runCurrent()
            assertEquals(0L, repository.state.value.sizeBytes)
            assertTrue(root.logs().isEmpty())
            assertEquals("unrelated", unrelated.readText())
            assertNotNull(events.listener)("XiaomiHttp", "HTTP 502")
            runCurrent()
        } finally {
            first.cancel()
            runCurrent()
        }
        assertNull(events.listener)
        val resumed = start(root, events)
        assertTrue(resumed.state.value.enabled)
        val contents = root.logs().single().readText()
        assertFalse("401" in contents)
        assertTrue("HTTP 502" in contents)
        assertTrue(resumed.setEnabled(false))
        assertFalse(DiagnosticLogFiles(root).isEnabled())
    }

    @Test
    fun expiresFromTheFirstRecordEvenWhileDisabledAndIdle() = withDirectory { root ->
        val events = DiagnosticEvents()
        val repository = start(root, events)
        assertTrue(repository.setEnabled(true))
        advanceTimeBy(60_000)
        assertNotNull(events.listener)("InstallTask", "Task restore failed")
        assertTrue(repository.setEnabled(false))
        advanceTimeBy(DiagnosticLogRetentionDays * 86_400_000L - 60_001)
        assertTrue(root.logs().isNotEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertTrue(root.logs().isEmpty())
        assertEquals(0L, repository.state.value.sizeBytes)
    }

    @Test
    fun rotationBoundsFilesWithinTheSameMillisecondAndTrimsOnRestart() = withDirectory { root ->
        val files = DiagnosticLogFiles(root)
        files.setEnabled(true)
        val limit = DiagnosticLogFileKiB * 1024
        val total = DiagnosticLogTotalMiB * 1024L * 1024
        val count = (total / limit).toInt()
        for (index in 0..count) files.append(0, "event-$index ".padEnd(limit - 32))
        assertTrue(files.sizeBytes <= total)
        val logs = root.logs()
        assertEquals(count, logs.size)
        assertTrue(logs.all { it.length() <= limit })
        assertTrue(logs.none { "event-0 " in it.readText() })
        assertTrue(logs.any { "event-$count " in it.readText() })
        val reopened = DiagnosticLogFiles(root)
        reopened.load(DiagnosticLogRetentionDays * 86_400_000L)
        assertTrue(root.logs().isEmpty())
        assertTrue(reopened.isEnabled())
    }

    @Test
    fun inaccessibleStorageDoesNotStartRecordingOrPreventRecovery() = withDirectory { root ->
        root.writeText("occupied")
        val events = DiagnosticEvents()
        val repository = start(root, events)
        assertFalse(repository.setEnabled(true))
        assertTrue(repository.state.value.storageError)
        assertNull(events.listener)
        assertEquals("occupied", root.readText())
        root.delete()
        assertTrue(repository.setEnabled(true))
        assertFalse(repository.state.value.storageError)
    }

    private fun TestScope.start(root: File, events: DiagnosticEvents, scope: CoroutineScope = backgroundScope) =
        DiagnosticLogRepositoryImpl(scope, events, StandardTestDispatcher(testScheduler), { testScheduler.currentTime }) {
            root
        }.also { runCurrent() }

    private fun File.logs() = listFiles().orEmpty().filter { it.name.startsWith("events-") && it.extension == "log" }

    private fun withDirectory(block: suspend TestScope.(File) -> Unit) = runTest {
        val directory = Files.createTempDirectory("diagnostics-test").toFile()
        try {
            block(File(directory, "logs"))
        } finally {
            directory.deleteRecursively()
        }
    }
}
