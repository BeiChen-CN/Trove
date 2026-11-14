package com.app.market.data.install.storage

internal const val STAGING_SPACE_HEADROOM = 64L * 1024 * 1024

/** 已分配块以 512 字节为单位；无效或溢出时不抵扣。 */
internal fun allocatedStagingBytes(blocks: Long, logicalSize: Long): Long =
    if (blocks < 0L || logicalSize < 0L || blocks > Long.MAX_VALUE / 512L) 0L
    else minOf(blocks * 512L, logicalSize)

internal fun stagingSpaceNeeded(
    requiredBytes: Long,
    allocatedBytes: Long,
    reserveSavedCopy: Boolean = false,
): Long {
    if (requiredBytes <= 0L) return 0L
    val remaining = requiredBytes - allocatedBytes.coerceIn(0L, requiredBytes)
    val sessionAndStaging = addStagingBytes(requiredBytes, remaining)
    val withSavedCopy = if (reserveSavedCopy) addStagingBytes(sessionAndStaging, requiredBytes) else sessionAndStaging
    return addStagingBytes(withSavedCopy, STAGING_SPACE_HEADROOM)
}

internal fun addStagingBytes(total: Long, bytes: Long): Long {
    val positive = bytes.coerceAtLeast(0L)
    return if (total > Long.MAX_VALUE - positive) Long.MAX_VALUE else total + positive
}
