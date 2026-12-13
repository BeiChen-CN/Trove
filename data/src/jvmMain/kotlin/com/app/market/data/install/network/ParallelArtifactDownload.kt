package com.app.market.data.install.network

import com.app.market.domain.model.download.DownloadRange
import kotlin.coroutines.coroutineContext
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal fun rangeIdentity(url: String, headers: Map<String, String>, size: Long, count: Int, etag: String, resolvedUrl: String = url): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fun add(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update("${bytes.size}:".toByteArray(Charsets.UTF_8))
        digest.update(bytes)
    }
    add(url)
    add(resolvedUrl)
    headers.entries.sortedWith(compareBy({ it.key.lowercase() }, { it.value })).forEach {
        add(it.key.lowercase())
        add(it.value)
    }
    add(size.toString())
    add(count.toString())
    add(etag)
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Android 安装包按字节范围并发下载；无法确认服务端语义时退回单连接。 */
internal class ParallelArtifactDownload(private val http: HttpClient) {
    private data class Probe(val size: Long, val etag: String?, val resolvedUrl: String)
    private data class Part(val start: Long, val end: Long) { val length get() = end - start + 1 }
    private class RangeUnsupported : IOException()

    private fun directory(target: File) = File(target.parentFile, "${target.name}.ranges")
    fun clear(target: File) { directory(target).deleteRecursively() }
    fun discardIncomplete(target: File) {
        if (directory(target).isDirectory) target.delete()
        clear(target)
    }

    suspend fun download(
        url: String,
        headers: Map<String, String>,
        target: File,
        expectedSize: Long,
        connections: Int,
        onBytes: suspend (Long) -> Unit,
    ): Boolean {
        val dir = directory(target)
        if (connections < 2 || expectedSize in 1 until MIN_SIZE || (target.isFile && !dir.isDirectory)) {
            if (dir.isDirectory) discardIncomplete(target) else clear(target)
            return false
        }
        // 网络异常需要保留检查点，等待后续重试；仅明确不支持 Range 时回退。
        val probe = probe(url, headers) ?: run { discardIncomplete(target); return false }
        if (probe.size < MIN_SIZE || (expectedSize > 0 && expectedSize != probe.size)) {
            discardIncomplete(target)
            return false
        }
        val identity = probe.etag?.takeIf { Regex("\"[\\x21\\x23-\\x7e\\x80-\\xff]*\"").matches(it) }
            ?: run { discardIncomplete(target); return false }
        val count = minOf(connections.coerceIn(2, 8).toLong(), probe.size / MIN_PART).toInt()
        val parts = (0 until count).map { index ->
            val start = probe.size / count * index + probe.size % count * index / count
            val next = probe.size / count * (index + 1) + probe.size % count * (index + 1) / count
            Part(start, next - 1)
        }
        val fingerprint = rangeIdentity(url, headers, probe.size, count, identity, probe.resolvedUrl)
        val data = File(dir, "data.tmp")
        val checkpoint = File(dir, "checkpoint")
        // 完成后的原子移动与清理目录之间可能发生崩溃；确认检查点后复用已发布文件。
        if (target.isFile && !data.exists()) {
            val published = readCheckpoint(checkpoint, target, fingerprint, probe.size, parts)
            if (published != null && parts.indices.all { published[it] == parts[it].length }) {
                clear(target)
                onBytes(probe.size)
                return true
            }
        }
        if (target.exists()) target.delete()
        var offsets = readCheckpoint(checkpoint, data, fingerprint, probe.size, parts)
        if (offsets == null) {
            clear(target)
            if (!dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create range directory")
            RandomAccessFile(data, "rw").use { it.setLength(probe.size); it.fd.sync() }
            offsets = LongArray(count)
            try {
                saveCheckpoint(dir, fingerprint, offsets)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                clear(target)
                return false
            }
        }
        val progress = offsets
        val restoredBytes = progress.sum()
        if (restoredBytes > 0) onBytes(restoredBytes)
        val lock = Mutex()
        val observer = coroutineContext[RangeObserver]
        val retries = BooleanArray(count)
        var lastReport = 0L
        suspend fun report(force: Boolean) {
            if (observer == null) return
            val now = System.nanoTime()
            if (!force && now - lastReport < 200_000_000L) return
            lastReport = now
            observer.report(parts.mapIndexed { i, part -> DownloadRange(progress[i], part.length, retries[i]) })
        }
        report(true)
        try {
            coroutineScope {
                parts.mapIndexed { index, part -> async {
                    var failures = 0
                    while (progress[index] < part.length) {
                        val offset = progress[index]
                        try {
                            fetch(url, headers, probe, data, part.start + offset, part.end, identity) { file, written ->
                                lock.withLock {
                                    // 先持久化数据，再原子替换进度；崩溃后最多重传未记录的数据。
                                    file.fd.sync()
                                    val updated = progress.copyOf()
                                    updated[index] += written
                                    saveCheckpoint(dir, fingerprint, updated)
                                    updated.copyInto(progress)
                                    val recovered = retries[index]
                                    retries[index] = false
                                    report(recovered || progress[index] == part.length)
                                    onBytes(progress.sum())
                                }
                            }
                            if (progress[index] < part.length) throw IOException("Incomplete range")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: RangeUnsupported) {
                            throw e
                        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                            throw e
                        } catch (e: Exception) {
                            lock.withLock {
                                retries[index] = true
                                report(true)
                            }
                            if (++failures >= 3) throw e
                        }
                    }
                } }.awaitAll()
            }
            Files.move(data.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            clear(target)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: RangeUnsupported) {
            retries.fill(false)
            clear(target)
            return false
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            retries.fill(false)
            clear(target)
            return false
        } finally {
            if (!retries.any { it }) observer?.report(emptyList())
        }
    }

    private fun readCheckpoint(file: File, data: File, fingerprint: String, size: Long, parts: List<Part>): LongArray? {
        return try {
            if (!data.isFile || data.length() != size) return null
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readUTF() != fingerprint || input.readInt() != parts.size) return null
                val offsets = LongArray(parts.size) { input.readLong() }
                if (offsets.indices.any { offsets[it] !in 0..parts[it].length } || input.read() != -1) null else offsets
            }
        } catch (_: IOException) { null }
    }

    private fun saveCheckpoint(dir: File, fingerprint: String, offsets: LongArray) {
        val temporary = File(dir, "checkpoint.tmp")
        FileOutputStream(temporary).use { stream ->
            val output = DataOutputStream(stream)
            output.writeUTF(fingerprint)
            output.writeInt(offsets.size)
            offsets.forEach(output::writeLong)
            output.flush()
            stream.fd.sync()
        }
        Files.move(temporary.toPath(), File(dir, "checkpoint").toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private suspend fun probe(url: String, headers: Map<String, String>): Probe? =
        http.getPackage(url, {
            headers.forEach { (k, v) -> if (k.lowercase() !in EXCLUDED_HEADERS) header(k, v) }
            header(HttpHeaders.AcceptEncoding, "identity")
            header(HttpHeaders.Range, "bytes=0-0")
        }) { response ->
            if (response.request.url.protocol != URLProtocol.HTTPS || response.status != HttpStatusCode.PartialContent ||
                response.headers[HttpHeaders.ContentEncoding]?.let { !it.equals("identity", ignoreCase = true) } == true) return@getPackage null
            val match = RANGE.matchEntire(response.headers[HttpHeaders.ContentRange].orEmpty()) ?: return@getPackage null
            if (match.groupValues[1] != "0" || match.groupValues[2] != "0") return@getPackage null
            val size = match.groupValues[3].toLongOrNull() ?: return@getPackage null
            Probe(size, response.headers[HttpHeaders.ETag], packageResourceIdentity(url, response.request.url.toString()))
        }

    private suspend fun fetch(
        url: String, headers: Map<String, String>, probe: Probe, data: File,
        start: Long, end: Long, etag: String, onProgress: suspend (RandomAccessFile, Long) -> Unit,
    ) {
        http.getPackage(url, {
            headers.forEach { (k, v) -> if (k.lowercase() !in EXCLUDED_HEADERS) header(k, v) }
            header(HttpHeaders.AcceptEncoding, "identity")
            header(HttpHeaders.Range, "bytes=$start-$end")
            header(HttpHeaders.IfRange, etag)
        }) { response ->
            // 强 ETag 只在同一资源范围内有效，重定向到另一资源时不能据此拼接分片。
            if (response.request.url.protocol != URLProtocol.HTTPS || packageResourceIdentity(url, response.request.url.toString()) != probe.resolvedUrl ||
                response.status != HttpStatusCode.PartialContent ||
                response.headers[HttpHeaders.ContentEncoding]?.let { !it.equals("identity", ignoreCase = true) } == true) throw RangeUnsupported()
            val match = RANGE.matchEntire(response.headers[HttpHeaders.ContentRange].orEmpty()) ?: throw RangeUnsupported()
            if (match.groupValues[1].toLongOrNull() != start || match.groupValues[2].toLongOrNull() != end ||
                match.groupValues[3].toLongOrNull() != probe.size || response.headers[HttpHeaders.ETag] != etag) throw RangeUnsupported()
            val channel = response.bodyAsChannel()
            RandomAccessFile(data, "rw").use { file ->
                file.seek(start)
                val buffer = ByteArray(128 * 1024)
                var remaining = end - start + 1
                while (remaining > 0) {
                    val read = channel.readAvailable(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) break
                    if (read == 0) continue
                    file.write(buffer, 0, read)
                    remaining -= read
                    onProgress(file, read.toLong())
                }
            }
        }
    }

    private companion object {
        const val MIN_SIZE = 4L * 1024 * 1024
        const val MIN_PART = 512L * 1024
        val RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)
        val EXCLUDED_HEADERS = setOf("host", "content-length", "range", "if-range", "accept-encoding")
    }
}
