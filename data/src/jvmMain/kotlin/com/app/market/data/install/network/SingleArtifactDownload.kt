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
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.coroutines.coroutineContext

internal class StaleSingleArtifact : IOException()

/** 单连接暂存只在服务端确认同一强 ETag 后追加。 */
internal class SingleArtifactDownload(private val http: HttpClient) {
    private fun metadata(target: File) = File(target.parentFile, "${target.name}.single-etag")
    fun clear(target: File) { Files.deleteIfExists(metadata(target).toPath()) }
    private fun strong(value: String?): Boolean = value != null &&
        Regex("\"[\\x21\\x23-\\x7e\\x80-\\xff]*\"").matches(value)

    private data class Identity(val etag: String, val urlHash: String, val requestIdentity: String)
    private fun urlHash(url: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(url.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private fun load(target: File): Identity? = try {
        java.io.DataInputStream(metadata(target).inputStream()).use {
            val identity = Identity(it.readUTF(), it.readUTF(), it.readUTF())
            if (it.read() == -1 && strong(identity.etag)) identity else null
        }
    } catch (_: IOException) { null }
    private fun save(target: File, identity: Identity) {
        val file = metadata(target)
        val temporary = File(file.parentFile, file.name + ".tmp")
        try {
            java.io.DataOutputStream(FileOutputStream(temporary)).use {
                it.writeUTF(identity.etag); it.writeUTF(identity.urlHash); it.writeUTF(identity.requestIdentity)
                it.flush()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    suspend fun download(
        url: String, headers: Map<String, String>, target: File, expectedSize: Long,
        onBytes: suspend (Long) -> Unit,
    ): Long {
        val identityFile = File(target.parentFile, "${target.name}.identity")
        val requestIdentity = identityFile.takeIf { it.isFile }?.readText().orEmpty()
        var offset = target.takeIf { it.isFile }?.length() ?: 0L
        var saved = load(target)?.takeIf { requestIdentity.isNotEmpty() && it.requestIdentity == requestIdentity }
        // 已满暂存文件仍需重新获取，避免仅凭大小认定远端内容未变。
        if (offset > 0 && (saved == null || (expectedSize > 0 && offset >= expectedSize))) {
            clear(target)
            if (!target.delete()) throw IOException("Cannot discard stale artifact")
            offset = 0
            saved = null
            onBytes(0)
        }
        val resume = saved
        if (offset > 0) onBytes(offset)
        return http.prepareGet(url) {
            headers.forEach { (name, value) ->
                if (listOf(HttpHeaders.Host, HttpHeaders.ContentLength, HttpHeaders.Range, HttpHeaders.IfRange, HttpHeaders.AcceptEncoding)
                        .none { name.equals(it, ignoreCase = true) }) header(name, value)
            }
            header(HttpHeaders.AcceptEncoding, "identity")
            if (offset > 0) {
                header(HttpHeaders.Range, "bytes=$offset-")
                header(HttpHeaders.IfRange, requireNotNull(resume).etag)
            }
        }.execute { response ->
            if (response.request.url.protocol != URLProtocol.HTTPS) throw IOException("Package redirect left HTTPS")
            val encoding = response.headers[HttpHeaders.ContentEncoding]
            if (encoding != null && !encoding.equals("identity", true)) throw StaleSingleArtifact()
            val resolvedUrl = response.request.url.toString()
            val responseTag = response.headers[HttpHeaders.ETag]
            val total: Long?
            if (offset > 0) {
                if (response.status != HttpStatusCode.PartialContent || responseTag != resume?.etag || urlHash(resolvedUrl) != resume?.urlHash) throw StaleSingleArtifact()
                val match = response.headers[HttpHeaders.ContentRange]?.let {
                    Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE).matchEntire(it.trim())
                } ?: throw StaleSingleArtifact()
                val start = match.groupValues[1].toLongOrNull() ?: throw StaleSingleArtifact()
                val end = match.groupValues[2].toLongOrNull() ?: throw StaleSingleArtifact()
                total = match.groupValues[3].toLongOrNull() ?: throw StaleSingleArtifact()
                if (start != offset || total <= start || end != total - 1 || (expectedSize > 0 && total != expectedSize)) throw StaleSingleArtifact()
            } else {
                if (response.status != HttpStatusCode.OK) throw IOException("Package download failed: HTTP ${response.status.value}")
                total = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                if (total != null && (total < 0 || (expectedSize > 0 && total != expectedSize))) throw StaleSingleArtifact()
                target.parentFile?.mkdirs()
                clear(target)
                // 先截断旧数据，再记录新身份，避免中途退出后将旧字节关联到新 ETag。
                FileOutputStream(target, false).close()
                if (strong(responseTag) && requestIdentity.isNotEmpty()) save(target, Identity(responseTag!!, urlHash(resolvedUrl), requestIdentity))
            }
            var transferred = offset
            FileOutputStream(target, offset > 0).buffered(128 * 1024).use { output ->
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    coroutineContext.ensureActive()
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read < 0) break
                    if (read == 0) continue
                    if (total != null && read.toLong() > total - transferred || expectedSize > 0 && read.toLong() > expectedSize - transferred) throw StaleSingleArtifact()
                    output.write(buffer, 0, read)
                    transferred += read
                    onBytes(transferred)
                }
            }
            if ((total != null && transferred != total) || (expectedSize > 0 && transferred != expectedSize)) throw IOException("Incomplete artifact: $transferred/${total ?: expectedSize}")
            transferred
        }
    }
}
