package com.app.market.data.install.network

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

internal fun rangeIdentity(url: String, headers: Map<String, String>, size: Long, count: Int, etag: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fun add(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update("${bytes.size}:".toByteArray(Charsets.UTF_8))
        digest.update(bytes)
    }
    add(url)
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
    private data class Probe(val size: Long, val etag: String?)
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
        // 上次进程可能在拼接时退出；目录存在时目标文件不是已验证的完整产物。
        if (dir.isDirectory) target.delete()
        if (connections < 2 || expectedSize in 1 until MIN_SIZE || (target.isFile && !dir.isDirectory)) {
            clear(target)
            return false
        }
        val probe = try {
            probe(url, headers)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        } ?: run { clear(target); return false }
        if (probe.size < MIN_SIZE || (expectedSize > 0 && expectedSize != probe.size)) {
            clear(target)
            return false
        }
        // 只有强 ETag 能证明暂停前后文件未改变；否则不得跨请求恢复旧分片。
        val identity = probe.etag?.takeIf { it.length >= 2 && it.first() == '"' && it.last() == '"' }
        // 没有强校验器时无法保证不同连接取得的是同一份文件。
        if (identity == null) { clear(target); return false }
        val count = connections.coerceIn(2, 8).coerceAtMost((probe.size / MIN_PART).toInt())
        val marker = File(dir, "identity")
        val fingerprint = rangeIdentity(url, headers, probe.size, count, identity)
        if (marker.takeIf { it.isFile }?.readText() != fingerprint) clear(target)
        dir.mkdirs()
        marker.writeText(fingerprint)
        val progressLock = Mutex()
        val parts = (0 until count).map { index ->
            val start = probe.size * index / count
            val end = probe.size * (index + 1) / count - 1
            Triple(File(dir, "$index.part"), start, end)
        }
        try {
            coroutineScope {
                parts.map { (file, start, end) -> async {
                    val length = end - start + 1
                    if (file.length() > length) file.delete()
                    var failures = 0
                    while (file.length() < length) {
                        val offset = file.length()
                        try {
                            fetch(url, headers, probe, file, start + offset, end, identity) {
                                progressLock.withLock { onBytes(parts.sumOf { it.first.length() }) }
                            }
                            if (file.length() < length) throw IOException("Incomplete range")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: RangeUnsupported) {
                            throw e
                        } catch (e: Exception) {
                            if (++failures >= 3) throw e
                        }
                    }
                } }.awaitAll()
            }
            FileOutputStream(target, false).buffered().use { output ->
                val buffer = ByteArray(128 * 1024)
                parts.forEach { (part, _, _) ->
                    part.inputStream().buffered().use { input ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
            if (target.length() != probe.size) throw IOException("Incomplete merged artifact")
            clear(target)
            return true
        } catch (e: CancellationException) {
            target.delete()
            throw e
        } catch (e: RangeUnsupported) {
            target.delete()
            clear(target)
            return false
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    private suspend fun probe(url: String, headers: Map<String, String>): Probe? =
        http.prepareGet(url) {
            headers.forEach { (k, v) -> if (k.lowercase() !in EXCLUDED_HEADERS) header(k, v) }
            header(HttpHeaders.AcceptEncoding, "identity")
            header(HttpHeaders.Range, "bytes=0-0")
        }.execute { response ->
            if (response.request.url.protocol != URLProtocol.HTTPS || response.status != HttpStatusCode.PartialContent) return@execute null
            val match = RANGE.matchEntire(response.headers[HttpHeaders.ContentRange].orEmpty()) ?: return@execute null
            if (match.groupValues[1] != "0" || match.groupValues[2] != "0") return@execute null
            val size = match.groupValues[3].toLongOrNull() ?: return@execute null
            Probe(size, response.headers[HttpHeaders.ETag])
        }

    private suspend fun fetch(
        url: String, headers: Map<String, String>, probe: Probe, file: File,
        start: Long, end: Long, etag: String?, onProgress: suspend () -> Unit,
    ) {
        http.prepareGet(url) {
            headers.forEach { (k, v) -> if (k.lowercase() !in EXCLUDED_HEADERS) header(k, v) }
            header(HttpHeaders.AcceptEncoding, "identity")
            header(HttpHeaders.Range, "bytes=$start-$end")
            if (etag != null) header(HttpHeaders.IfRange, etag)
        }.execute { response ->
            if (response.request.url.protocol != URLProtocol.HTTPS || response.status != HttpStatusCode.PartialContent) throw RangeUnsupported()
            val match = RANGE.matchEntire(response.headers[HttpHeaders.ContentRange].orEmpty()) ?: throw RangeUnsupported()
            if (match.groupValues[1].toLongOrNull() != start || match.groupValues[2].toLongOrNull() != end ||
                match.groupValues[3].toLongOrNull() != probe.size ||
                (etag != null && response.headers[HttpHeaders.ETag] != etag)) throw RangeUnsupported()
            val channel = response.bodyAsChannel()
            FileOutputStream(file, true).buffered().use { output ->
                val buffer = ByteArray(128 * 1024)
                var remaining = end - start + 1
                while (remaining > 0) {
                    val read = channel.readAvailable(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) break
                    if (read == 0) continue
                    output.write(buffer, 0, read)
                    output.flush()
                    remaining -= read
                    onProgress()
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
