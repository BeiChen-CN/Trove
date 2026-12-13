package com.app.market.data.store

import com.app.market.data.repository.ReleaseTestPreferences
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.repository.ProxyProtocol
import com.app.market.domain.repository.SourceProxySettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceProxyRepositoryTest {
    @Test
    fun persistsSelectedStoresWithoutApplyingInvalidEdits() = runBlocking {
        val preferences = ReleaseTestPreferences()
        val repository = SourceProxyRepositoryImpl(preferences)
        assertFalse(repository.current().enabled)
        val value = SourceProxySettings(true, ProxyProtocol.SOCKS5, "localhost", 1080, setOf(AppSource.GITHUB, AppSource.GAME4399))
        repository.save(value)
        for (invalid in listOf(value.copy(host = "http://localhost"), value.copy(host = "user:pass@local"),
            value.copy(port = 65536), value.copy(port = 0), value.copy(sources = emptySet()))) {
            assertFailsWith<IllegalArgumentException> { repository.save(invalid) }
        }
        val stored = SourceProxyRepositoryImpl(preferences).current()
        assertEquals(value, stored)
        assertTrue(stored.appliesTo(AppSource.GAME4399))
        assertFalse(stored.appliesTo(AppSource.GITLAB))
        assertTrue(stored.copy(sources = setOf(AppSource.FDROID)).appliesTo(AppSource.FDROID_TUNA))
        repository.save(value.copy(enabled = false))
        assertFalse(SourceProxyRepositoryImpl(preferences).current().appliesTo(AppSource.GITHUB))
    }
}
