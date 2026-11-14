package com.app.market.data.install.storage

import kotlin.test.Test
import kotlin.test.assertEquals

class StagingSpaceTest {
    @Test
    fun sparseFileReceivesOnlyAllocatedBlockCredit() {
        val size = 100L * 1024 * 1024
        val allocated = allocatedStagingBytes(20L * 1024 * 1024 / 512, size)
        assertEquals(20L * 1024 * 1024, allocated)
        assertEquals(180L * 1024 * 1024 + STAGING_SPACE_HEADROOM, stagingSpaceNeeded(size, allocated))
        assertEquals(0L, allocatedStagingBytes(0, size))
    }

    @Test
    fun allocationIsCappedAndInvalidStatisticsReceiveNoCredit() {
        assertEquals(1000L, allocatedStagingBytes(3, 1000))
        assertEquals(0L, allocatedStagingBytes(-1, 1000))
        assertEquals(0L, allocatedStagingBytes(1, -1))
        assertEquals(0L, allocatedStagingBytes(Long.MAX_VALUE, Long.MAX_VALUE))
        assertEquals(1000L + STAGING_SPACE_HEADROOM, stagingSpaceNeeded(1000, Long.MAX_VALUE))
        assertEquals(2000L + STAGING_SPACE_HEADROOM, stagingSpaceNeeded(1000, -1))
    }

    @Test
    fun savedCopyAddsOneFullCopyWithoutReducingExistingCredit() {
        val size = 100L * 1024 * 1024
        val allocated = 20L * 1024 * 1024
        assertEquals(280L * 1024 * 1024 + STAGING_SPACE_HEADROOM, stagingSpaceNeeded(size, allocated, true))
        assertEquals(200L * 1024 * 1024 + STAGING_SPACE_HEADROOM, stagingSpaceNeeded(size, size, true))
        assertEquals(180L * 1024 * 1024 + STAGING_SPACE_HEADROOM, stagingSpaceNeeded(size, allocated, false))
        assertEquals(0L, stagingSpaceNeeded(0, 0, true))
        assertEquals(0L, stagingSpaceNeeded(-1, 0, true))
    }

    @Test
    fun sumsAndRequiredSpaceSaturateWithoutOverflow() {
        assertEquals(Long.MAX_VALUE, addStagingBytes(Long.MAX_VALUE - 1, 2))
        assertEquals(10L, addStagingBytes(10, -1))
        assertEquals(Long.MAX_VALUE, stagingSpaceNeeded(Long.MAX_VALUE, Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, stagingSpaceNeeded(Long.MAX_VALUE / 2, 0))
        assertEquals(Long.MAX_VALUE, stagingSpaceNeeded(Long.MAX_VALUE / 2, Long.MAX_VALUE, true))
        assertEquals(Long.MAX_VALUE, stagingSpaceNeeded(Long.MAX_VALUE / 3, 0, true))
        assertEquals(0L, stagingSpaceNeeded(0, 0))
        assertEquals(0L, stagingSpaceNeeded(-1, 0))
    }
}
