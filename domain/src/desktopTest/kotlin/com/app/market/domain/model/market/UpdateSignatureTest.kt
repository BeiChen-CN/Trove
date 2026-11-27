package com.app.market.domain.model.market

import kotlin.test.Test
import kotlin.test.assertEquals

class UpdateSignatureTest {
    @Test
    fun comparesKnownCertificateFingerprintsAndLeavesMissingDataUnknown() {
        val current = "a".repeat(64)
        val previous = "b".repeat(64)
        val unrelated = "c".repeat(64)
        assertEquals(UpdateSignature.MATCH, compareUpdateSignatures(listOf(current, previous), listOf(previous.uppercase())))
        assertEquals(UpdateSignature.DIFFERENT, compareUpdateSignatures(listOf(current), listOf(unrelated)))
        assertEquals(UpdateSignature.UNKNOWN, compareUpdateSignatures(listOf(current), listOf("not-a-fingerprint")))
        assertEquals(UpdateSignature.UNKNOWN, compareUpdateSignatures(emptyList(), listOf(current)))
    }
}
