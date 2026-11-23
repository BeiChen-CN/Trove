package com.app.market.data.local.cache

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class JvmPageContentStore(
    directory: File,
    private val maxEntryBytes: Int = 512 * 1024,
    private val maxBytes: Long = 16L * 1024 * 1024,
    private val maxEntries: Int = 128,
    private val lifetimeMillis: Long = 7L * 24 * 60 * 60 * 1000,
    private val now: () -> Long = System::currentTimeMillis,
) : PageContentStore {
    private val root = directory.toPath()
    private val mutex = Mutex()

    init {
        require(maxEntryBytes > Long.SIZE_BYTES && maxBytes >= maxEntryBytes && maxEntries > 0 && lifetimeMillis > 0)
    }

    override suspend fun read(key: String): String? = disk(null) {
        val path = pathFor(key)
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return@disk null
        val time = now()
        val size = Files.size(path)
        if (size !in (Long.SIZE_BYTES + 1L)..maxEntryBytes.toLong()) {
            Files.deleteIfExists(path)
            return@disk null
        }
        val content = try {
            DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS).buffered()).use { input ->
                val writtenAt = input.readLong()
                if (expired(writtenAt, time)) return@use null
                val bytes = ByteArray((size - Long.SIZE_BYTES).toInt())
                input.readFully(bytes)
                if (input.read() != -1) null else bytes.decodeToString(throwOnInvalidSequence = true)
            }
        } catch (_: EOFException) {
            null
        } catch (_: java.nio.charset.CharacterCodingException) {
            null
        }
        if (content == null) Files.deleteIfExists(path)
        else runCatching { Files.setLastModifiedTime(path, FileTime.fromMillis(time)) }
        content
    }

    override suspend fun write(key: String, content: String) = disk(Unit) {
        if (content.length > maxEntryBytes - Long.SIZE_BYTES) return@disk
        val bytes = content.encodeToByteArray()
        val size = bytes.size + Long.SIZE_BYTES.toLong()
        if (bytes.isEmpty() || size > maxEntryBytes) return@disk
        Files.createDirectories(root)
        val path = pathFor(key)
        val time = now()
        trim(path, size, time)
        val temporary = Files.createTempFile(root, "page-", ".tmp")
        try {
            DataOutputStream(Files.newOutputStream(temporary).buffered()).use {
                it.writeLong(time)
                it.write(bytes)
            }
            Files.setLastModifiedTime(temporary, FileTime.fromMillis(time))
            Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
        Unit
    }

    override suspend fun remove(key: String) = disk(Unit) {
        Files.deleteIfExists(pathFor(key))
        Unit
    }

    private fun trim(replacing: Path, incoming: Long, time: Long) {
        val entries = Files.newDirectoryStream(root).use { files ->
            files.mapNotNull { path ->
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return@mapNotNull null
                val name = path.fileName.toString()
                if (name.startsWith("page-") && name.endsWith(".tmp")) {
                    Files.deleteIfExists(path)
                    return@mapNotNull null
                }
                if (path == replacing || !entryName.matches(name)) return@mapNotNull null
                val size = Files.size(path)
                val written = if (size in (Long.SIZE_BYTES + 1L)..maxEntryBytes.toLong()) {
                    DataInputStream(Files.newInputStream(path, NOFOLLOW_LINKS)).use { it.readLong() }
                } else 0L
                if (expired(written, time)) {
                    Files.deleteIfExists(path)
                    return@mapNotNull null
                }
                Entry(path, size, Files.getLastModifiedTime(path, NOFOLLOW_LINKS).toMillis())
            }
        }.sortedByDescending(Entry::accessedAt)
        var remainingBytes = maxBytes - incoming
        var remainingEntries = maxEntries - 1
        for (entry in entries) {
            if (remainingEntries > 0 && remainingBytes >= entry.size) {
                remainingBytes -= entry.size
                remainingEntries--
            } else Files.deleteIfExists(entry.path)
        }
    }

    private fun expired(writtenAt: Long, time: Long): Boolean =
        writtenAt <= 0 || writtenAt > time || time - writtenAt >= lifetimeMillis

    private fun pathFor(key: String): Path {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())
        return root.resolve(digest.toHexString() + ".page")
    }

    private suspend fun <T> disk(fallback: T, operation: () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                operation()
            } catch (_: IOException) {
                fallback
            } catch (_: SecurityException) {
                fallback
            }
        }
    }

    private data class Entry(val path: Path, val size: Long, val accessedAt: Long)

    private companion object {
        val entryName = Regex("[0-9a-f]{64}\\.page")
    }
}
