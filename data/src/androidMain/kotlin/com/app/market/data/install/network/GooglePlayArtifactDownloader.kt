package com.app.market.data.install.network

import com.app.market.data.install.InstallPipelineException
import com.app.market.data.remote.google.GooglePlayDeliveryClient
import com.app.market.data.remote.google.GooglePlayFileCredentials
import com.app.market.domain.model.install.InstallArtifact
import com.app.market.domain.model.install.InstallFailureCode
import com.app.market.domain.model.install.InstallSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** Play 凭据只存在于请求期间；暂存文件始终重新下载，避免将不同版本的数据拼接。 */
internal class GooglePlayArtifactDownloader(
    private val resolveCredentials: suspend (InstallSource.GooglePlay, InstallArtifact) -> GooglePlayFileCredentials = defaultCredentialResolver(),
    private val http: HttpClient = secureGooglePlayHttpClient(),
) {

    suspend fun stage(
        source: InstallSource.GooglePlay,
        artifact: InstallArtifact,
        target: File,
        onProgress: suspend (Long, Long) -> Unit,
    ) {
        var complete = false
        try {
            val checksum = artifact.checksum.trim().lowercase(Locale.ROOT)
            if (artifact.size <= 0L) throw failure(InstallFailureCode.INTEGRITY, "Invalid Google Play artifact size")
            val algorithm = when (checksum.length) {
                32 -> "MD5"
                40 -> "SHA-1"
                64 -> "SHA-256"
                else -> throw failure(InstallFailureCode.INTEGRITY, "Invalid Google Play checksum")
            }
            if (checksum.any { it !in '0'..'9' && it !in 'a'..'f' }) {
                throw failure(InstallFailureCode.INTEGRITY, "Invalid Google Play checksum")
            }
            if (target.exists() && !target.delete()) {
                throw failure(InstallFailureCode.STORAGE, "Unable to clear staged Google Play artifact")
            }
            target.parentFile?.mkdirs()
            onProgress(0L, artifact.size)
            for (attempt in 0..1) {
                coroutineContext.ensureActive()
                val credentials = resolveCredentials(source, artifact)
                val origin = checkedUrl(credentials.url)
                val cookie = credentials.cookies.joinToString("; ") { (name, value) -> "$name=$value" }
                val digest = MessageDigest.getInstance(algorithm)
                when (download(origin, cookie, target, artifact.size, digest, onProgress)) {
                    DownloadResult.EXPIRED -> {
                        if (target.exists() && !target.delete()) {
                            throw failure(InstallFailureCode.STORAGE, "Unable to clear staged Google Play artifact")
                        }
                        if (attempt == 1) throw failure(InstallFailureCode.NETWORK, "Google Play download credentials expired")
                        onProgress(0L, artifact.size)
                    }
                    DownloadResult.COMPLETE -> {
                        if (artifact.size > 0L && target.length() != artifact.size) {
                            throw failure(InstallFailureCode.INTEGRITY, "Google Play artifact size mismatch")
                        }
                        if (digest.digest().joinToString("") { "%02x".format(it) } != checksum) {
                            throw failure(InstallFailureCode.INTEGRITY, "Google Play artifact checksum mismatch")
                        }
                        complete = true
                        return
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: InstallPipelineException) {
            throw error
        } catch (_: Exception) {
            // 上游异常可能包含签名 URL，绝不传播到任务状态或日志。
            throw failure(InstallFailureCode.NETWORK, "Google Play artifact download failed")
        } finally {
            if (!complete) target.delete()
        }
    }

    private suspend fun download(
        origin: HttpUrl,
        cookie: String,
        target: File,
        expectedSize: Long,
        digest: MessageDigest,
        onProgress: suspend (Long, Long) -> Unit,
    ): DownloadResult {
        var url = origin
        repeat(6) { redirectCount ->
            val result = http.prepareGet(url.toString()) {
                header(HttpHeaders.AcceptEncoding, "identity")
                if (sameOrigin(url, origin) && cookie.isNotEmpty()) header(HttpHeaders.Cookie, cookie)
            }.execute { response ->
                when (response.status.value) {
                    301, 302, 303, 307, 308 -> {
                        if (redirectCount == 5) throw failure(InstallFailureCode.NETWORK, "Too many Google Play redirects")
                        val location = response.headers[HttpHeaders.Location]
                            ?: throw failure(InstallFailureCode.NETWORK, "Invalid Google Play redirect")
                        val next = url.resolve(location)
                            ?: throw failure(InstallFailureCode.NETWORK, "Invalid Google Play redirect")
                        Next.Redirect(checkedUrl(next.toString()))
                    }
                    401, 403, 410 -> Next.Finished(DownloadResult.EXPIRED)
                    else -> {
                        if (!response.status.isSuccess() || response.status.value != 200) {
                            throw failure(InstallFailureCode.NETWORK, "Google Play download failed: HTTP ${response.status.value}")
                        }
                        val channel = response.bodyAsChannel()
                        var total = 0L
                        val output = storageOperation { FileOutputStream(target, false).buffered(BUFFER_SIZE) }
                        output.use {
                            val buffer = ByteArray(BUFFER_SIZE)
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = channel.readAvailable(buffer, 0, buffer.size)
                                if (read < 0) break
                                if (read == 0) continue
                                total += read
                                if (expectedSize > 0L && total > expectedSize) {
                                    throw failure(InstallFailureCode.INTEGRITY, "Google Play artifact size mismatch")
                                }
                                storageOperation { output.write(buffer, 0, read) }
                                digest.update(buffer, 0, read)
                                onProgress(total, expectedSize)
                            }
                            storageOperation { output.flush() }
                        }
                        Next.Finished(DownloadResult.COMPLETE)
                    }
                }
            }
            when (result) {
                is Next.Redirect -> url = result.url
                is Next.Finished -> return result.result
            }
        }
        throw failure(InstallFailureCode.NETWORK, "Too many Google Play redirects")
    }

    private fun checkedUrl(raw: String): HttpUrl {
        val url = raw.toHttpUrlOrNull()
        if (url == null || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw failure(InstallFailureCode.NETWORK, "Invalid Google Play download URL")
        }
        return url
    }

    private fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme == b.scheme && a.host == b.host && a.port == b.port

    private inline fun <T> storageOperation(action: () -> T): T = try {
        action()
    } catch (_: IOException) {
        throw failure(InstallFailureCode.STORAGE, "Unable to write staged Google Play artifact")
    }

    private fun failure(code: InstallFailureCode, message: String) = InstallPipelineException(code, message)

    private enum class DownloadResult { COMPLETE, EXPIRED }
    private sealed interface Next {
        data class Redirect(val url: HttpUrl) : Next
        data class Finished(val result: DownloadResult) : Next
    }
    private companion object { const val BUFFER_SIZE = 128 * 1024 }
}

private fun defaultCredentialResolver(): suspend (InstallSource.GooglePlay, InstallArtifact) -> GooglePlayFileCredentials {
    val clients = java.util.concurrent.ConcurrentHashMap<com.app.market.domain.model.download.GooglePlayDeviceSnapshot, GooglePlayDeliveryClient>()
    return { source, artifact ->
        val snapshot = source.deviceSnapshot ?: com.app.market.data.remote.google.legacyGooglePlaySnapshot()
        val delivery = clients.computeIfAbsent(snapshot) { GooglePlayDeliveryClient(it) }
        delivery.credentials(
            source.packageName, source.versionCode, source.offerType, source.splitKey,
            artifact.size, artifact.checksum.trim().lowercase(Locale.ROOT),
        )
    }
}

private fun secureGooglePlayHttpClient(): HttpClient = HttpClient(CIO) {
    expectSuccess = false
    followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
        connectTimeoutMillis = 20_000L
        socketTimeoutMillis = 60_000L
    }
}
