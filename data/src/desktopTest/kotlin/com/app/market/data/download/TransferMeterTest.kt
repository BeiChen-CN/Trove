package com.app.market.data.download

import kotlin.test.Test
import kotlin.test.assertEquals

class TransferMeterTest {
    @Test
    fun skipsRestoredBytesAndMeasuresOnlyNewDataAcrossRestarts() {
        val meter = TransferMeter()
        meter.observe(50_000)
        meter.observe(52_000)
        assertEquals(1_000L, meter.sample(2_000_000_000))
        assertEquals(0L, meter.sample(1_000_000_000))
        meter.observe(0)
        meter.observe(300)
        assertEquals(600L, meter.sample(500_000_000))
    }
}
