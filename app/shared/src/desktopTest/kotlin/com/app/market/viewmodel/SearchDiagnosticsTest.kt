package com.app.market.viewmodel

import com.app.market.domain.model.market.AppSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchDiagnosticsTest {
    @Test
    fun recordsOnlyWhileEnabledAndKeepsRecentPages() = runTest {
        val buffer = SearchDiagnosticBuffer(capacity = 2)
        var enabled = false
        suspend fun fetch(page: Int) = diagnoseSearchPage(
            enabled = { enabled }, source = AppSource.HONOR, page = page, buffer = buffer,
            count = { value: List<Int> -> value.size }, search = { listOf(1, 2) },
        )
        fetch(0)
        assertTrue(buffer.events.value.isEmpty())
        enabled = true
        fetch(1)
        fetch(2)
        fetch(3)
        assertEquals(listOf(2, 3), buffer.events.value.map { it.page })
        assertTrue(buffer.events.value.all { it.source == AppSource.HONOR && it.resultCount == 2 && it.error == null && it.elapsedMs >= 0 })
        buffer.clear()
        assertTrue(buffer.events.value.isEmpty())
    }

    @Test
    fun failureReportExcludesExceptionContents() = runTest {
        val buffer = SearchDiagnosticBuffer()
        val secret = "keyword package.name https://example.test Authorization raw exception"
        val result = diagnoseSearchPage<List<Int>>(
            enabled = { true }, source = AppSource.HONOR, page = 7, buffer = buffer,
            count = { it.size }, search = { error(secret) },
        )
        assertTrue(result.isFailure)
        assertEquals(SearchDiagnosticError.OTHER, buffer.events.value.single().error)
        val report = formatSearchDiagnostics(buffer.events.value)
        assertEquals("source=HONOR page=7", report.substringBefore(" elapsed_ms="))
        assertFalse(report.contains(secret))
        assertFalse(report.contains("keyword"))
        assertFalse(report.contains("package.name"))
        assertFalse(report.contains("example.test"))
        assertFalse(report.contains("Authorization"))
    }

    @Test
    fun cancellationPropagatesAndDisabledDuringRequestIsNotRecorded() = runTest {
        val buffer = SearchDiagnosticBuffer()
        assertFailsWith<CancellationException> {
            diagnoseSearchPage<List<Int>>(
                enabled = { true }, source = AppSource.HONOR, page = 0, buffer = buffer,
                count = { it.size }, search = { throw CancellationException("secret") },
            )
        }
        var enabled = true
        diagnoseSearchPage(
            enabled = { enabled }, source = AppSource.HONOR, page = 1, buffer = buffer,
            count = { value: List<Int> -> value.size }, search = { enabled = false; emptyList() },
        )
        assertTrue(buffer.events.value.isEmpty())
    }
}
