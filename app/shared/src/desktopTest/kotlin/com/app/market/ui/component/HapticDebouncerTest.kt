package com.app.market.ui.component

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HapticDebouncerTest {
    @Test
    fun suppressesBackToBackTriggersWithinWindow() {
        val debouncer = HapticDebouncer(windowMs = 1_000L)
        assertTrue(debouncer.tryAcquire())
        assertFalse(debouncer.tryAcquire())
    }

    @Test
    fun markTriggeredBlocksImmediateAcquire() {
        val debouncer = HapticDebouncer(windowMs = 1_000L)
        debouncer.markTriggered()
        assertFalse(debouncer.tryAcquire())
    }

    @Test
    fun zeroWindowAllowsImmediateRepeat() {
        val debouncer = HapticDebouncer(windowMs = 0L)
        assertTrue(debouncer.tryAcquire())
        assertTrue(debouncer.tryAcquire())
    }
}
