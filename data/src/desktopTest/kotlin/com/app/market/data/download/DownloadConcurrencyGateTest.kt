package com.app.market.data.download

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadConcurrencyGateTest {
    @Test
    fun changingLimitWakesWaitersAndLoweringDoesNotInterruptActiveTasks() = runTest {
        val limit = MutableStateFlow(1)
        val gate = DownloadConcurrencyGate(limit, backgroundScope)
        gate.acquire()
        val second = async { gate.acquire() }
        runCurrent()
        assertFalse(second.isCompleted)
        limit.value = 2
        runCurrent()
        assertTrue(second.isCompleted)
        limit.value = 1
        val third = async { gate.acquire() }
        runCurrent()
        assertFalse(third.isCompleted)
        gate.release()
        runCurrent()
        assertFalse(third.isCompleted)
        gate.release()
        runCurrent()
        assertTrue(third.isCompleted)
        gate.release()
    }

    @Test
    fun waitsForPersistedLimitBeforeGrantingSlot() = runTest {
        val ready = CompletableDeferred<Int>()
        val gate = DownloadConcurrencyGate(flow { emit(ready.await()) }, backgroundScope)
        val waiting = async { gate.acquire() }
        runCurrent()
        assertFalse(waiting.isCompleted)
        ready.complete(1)
        runCurrent()
        assertTrue(waiting.isCompleted)
        gate.release()
    }

    @Test
    fun failedPreferenceReadUsesDefaultLimit() = runTest {
        val gate = DownloadConcurrencyGate(flow<Int> { error("read failed") }, backgroundScope)
        repeat(3) { gate.acquire() }
        val fourth = async { gate.acquire() }
        runCurrent()
        assertFalse(fourth.isCompleted)
        gate.release()
        runCurrent()
        assertTrue(fourth.isCompleted)
        repeat(3) { gate.release() }
    }

    @Test
    fun cancelledWaiterDoesNotLeakSlot() = runTest {
        val gate = DownloadConcurrencyGate(MutableStateFlow(1), backgroundScope)
        gate.acquire()
        val waiting = async { gate.acquire() }
        runCurrent()
        waiting.cancel()
        gate.release()
        gate.acquire()
        gate.release()
    }
}
