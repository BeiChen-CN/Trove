package com.app.market.data.local.cache

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class JvmPageContentStoreTest {
    @Test
    fun retainsEntriesAcrossInstancesAndExpiresFromWriteTime() = runBlocking {
        withDirectory { directory ->
            var time = 1_000L
            JvmPageContentStore(directory, lifetimeMillis = 100, now = { time }).write("public/app", "cached")
            val reopened = JvmPageContentStore(directory, lifetimeMillis = 100, now = { time })
            time += 99
            assertEquals("cached", reopened.read("public/app"))
            time++
            assertNull(reopened.read("public/app"))
            assertTrue(directory.listFiles().orEmpty().none { it.extension == "page" })
        }
    }

    @Test
    fun enforcesEntryAndTotalLimitsInMostRecentlyUsedOrder() = runBlocking {
        withDirectory { directory ->
            var time = 1_000L
            val store = JvmPageContentStore(directory, maxEntryBytes = 48, maxBytes = 64, maxEntries = 2, now = { time++ })
            store.write("first", "a".repeat(24))
            store.write("second", "b".repeat(24))
            assertEquals("a".repeat(24), store.read("first"))
            store.write("third", "c".repeat(24))
            assertNull(store.read("second"))
            assertEquals("c".repeat(24), store.read("third"))
            store.write("oversized", "黏".repeat(20))
            assertNull(store.read("oversized"))
            assertTrue(directory.listFiles().orEmpty().filter { it.extension == "page" }.sumOf(File::length) <= 64)
        }
    }

    @Test
    fun treatsTruncatedEntriesAndUnavailableStorageAsCacheMisses() = runBlocking {
        withDirectory { directory ->
            val store = JvmPageContentStore(directory)
            store.write("app", "content")
            directory.listFiles().orEmpty().single { it.extension == "page" }.writeText("broken")
            assertNull(store.read("app"))
            val blockedPath = File(directory, "not-a-directory").apply { writeText("file") }
            val unavailable = JvmPageContentStore(blockedPath)
            unavailable.write("app", "content")
            assertNull(unavailable.read("app"))
        }
    }

    private suspend fun withDirectory(test: suspend (File) -> Unit) {
        val directory = createTempDirectory("trove-page-cache-test-").toFile()
        try {
            test(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}
