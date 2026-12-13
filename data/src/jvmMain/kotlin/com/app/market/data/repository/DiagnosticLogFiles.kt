package com.app.market.data.repository

import com.app.market.domain.repository.DiagnosticLogFileKiB
import com.app.market.domain.repository.DiagnosticLogRetentionDays
import com.app.market.domain.repository.DiagnosticLogTotalMiB
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant

/** 仅由日志写入协程访问。按首条记录时间过期，持续写入也不会延长旧记录的保留期。 */
internal class DiagnosticLogFiles(directory: File) {
    private val root = directory.toPath()
    private val optIn = root.resolve("enabled")
    private val segments = mutableListOf<Segment>()
    val sizeBytes: Long get() = segments.sumOf { it.size }
    val nextExpiry: Long? get() = segments.firstOrNull()?.let { it.start + LIFETIME }

    fun isEnabled(): Boolean {
        checkDirectory()
        return Files.isRegularFile(optIn, NOFOLLOW_LINKS)
    }

    fun setEnabled(enabled: Boolean) {
        checkDirectory()
        if (enabled) {
            if (!Files.exists(root, NOFOLLOW_LINKS)) {
                if ("posix" in root.fileSystem.supportedFileAttributeViews()) {
                    Files.createDirectories(root, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
                } else {
                    Files.createDirectories(root)
                }
            }
            if (!Files.isRegularFile(optIn, NOFOLLOW_LINKS)) Files.createFile(optIn)
        } else {
            Files.deleteIfExists(optIn)
        }
    }

    private fun checkDirectory() {
        if (Files.exists(root, NOFOLLOW_LINKS) && !Files.isDirectory(root, NOFOLLOW_LINKS)) {
            throw IOException("Invalid diagnostic log directory")
        }
    }

    fun load(now: Long, clear: Boolean = false) {
        checkDirectory()
        segments.clear()
        if (Files.notExists(root, NOFOLLOW_LINKS)) return
        Files.newDirectoryStream(root).use { entries ->
            for (path in entries) {
                val match = FILE_NAME.matchEntire(path.fileName.toString()) ?: continue
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) continue
                val start = match.groupValues[1].toLongOrNull() ?: continue
                val index = match.groupValues[2].toIntOrNull() ?: continue
                val size = Files.size(path)
                if (clear || start > now || now - start >= LIFETIME || size !in 1L..FILE_LIMIT) {
                    Files.deleteIfExists(path)
                } else {
                    segments.add(Segment(path, start, index, size))
                }
            }
        }
        segments.sortWith(compareBy(Segment::start, Segment::index))
        while (segments.size > MAX_FILES) removeOldest()
    }

    fun append(now: Long, event: String) {
        checkDirectory()
        val bytes = "${Instant.ofEpochMilli(now)} $event\n".encodeToByteArray()
        require(bytes.size <= FILE_LIMIT)
        if (segments.isNotEmpty() && segments.last().start > now) load(now)
        while (segments.isNotEmpty() && now - segments.first().start >= LIFETIME) removeOldest()
        val latest = segments.lastOrNull()
        if (latest != null && now - latest.start < DAY && latest.size + bytes.size <= FILE_LIMIT) {
            Files.write(latest.path, bytes, APPEND, NOFOLLOW_LINKS)
            latest.size += bytes.size
        } else {
            if (segments.size == MAX_FILES) removeOldest()
            val index = if (latest != null && latest.start == now) latest.index + 1 else 0
            val path = root.resolve("events-$now-$index.log")
            Files.write(path, bytes, CREATE_NEW)
            segments.add(Segment(path, now, index, bytes.size.toLong()))
        }
    }

    private fun removeOldest() {
        Files.deleteIfExists(segments.first().path)
        segments.removeAt(0)
    }

    private data class Segment(val path: Path, val start: Long, val index: Int, var size: Long)

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
        const val LIFETIME = DiagnosticLogRetentionDays * DAY
        const val FILE_LIMIT = DiagnosticLogFileKiB * 1024L
        const val MAX_FILES = DiagnosticLogTotalMiB * 1024 / DiagnosticLogFileKiB
        val FILE_NAME = Regex("events-([0-9]+)-([0-9]+)\\.log")
    }
}
