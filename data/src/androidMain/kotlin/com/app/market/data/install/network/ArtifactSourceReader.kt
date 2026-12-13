package com.app.market.data.install.network

import com.app.market.data.install.DeltaFallbackBus
import com.app.market.data.install.InstallPipelineException
import com.app.market.data.install.patch.DeltaPatchEngine
import com.app.market.data.install.storage.MediaStorePackageStore
import com.app.market.data.platform.debugLog
import com.app.market.domain.model.install.InstallArtifact
import com.app.market.domain.model.install.InstallRequest
import com.app.market.domain.model.install.InstallFailureCode
import com.app.market.domain.model.install.InstallSource
import com.app.market.domain.repository.InstallerPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** 暂存数据与远端不一致（Range 被拒 / 校验失败），需要清空重下。 */
private class StaleStagingException : Exception()

internal class ArtifactSourceReader(
    private val http: InstallHttpClient,
    private val packageStore: MediaStorePackageStore,
    private val deltaFallbacks: DeltaFallbackBus,
    private val preferences: InstallerPreferencesRepository,
    private val system: SystemPackageDownloader,
) {
    private val parallelDownload = ParallelArtifactDownload(http.client)
    private val singleDownload = SingleArtifactDownload(http.client)
    private val googlePlayDownload = GooglePlayArtifactDownloader(http.client)
    /**
     * 确保 [artifact] 完整落在 [target]（增量补丁暂存在 [patchTarget]）；已有字节走 Range 续传。
     * [onProgress] 同时回调已传输字节与当前分母——增量降级为全量时分母会从补丁大小切到整包大小。
     */
    suspend fun stage(
        request: InstallRequest,
        artifact: InstallArtifact,
        target: File,
        patchTarget: File,
        onProgress: suspend (transferred: Long, total: Long) -> Unit,
    ) {
        when (val source = artifact.source) {
            is InstallSource.Remote -> if (system.stageIfEligible(request, target, onProgress)) {
                try {
                    verifyStaged(target, artifact)
                } catch (error: InstallPipelineException) {
                    target.delete()
                    throw error
                }
            } else stageRemote(source, target, artifact.size, artifact.checksum) { bytes ->
                onProgress(bytes, artifact.size)
            }

            is InstallSource.Delta -> stageDelta(source, artifact, target, patchTarget, onProgress)
            is InstallSource.GooglePlay -> googlePlayDownload.stage(source, artifact, target, onProgress)
            is InstallSource.Local -> Unit
        }
    }

    /** 将已暂存的 [staged]（本地源则直接读源）流拷贝到 [outputs]。 */
    suspend fun copyTo(
        artifact: InstallArtifact,
        staged: File?,
        outputs: List<OutputStream>,
        onBytes: suspend (Long) -> Unit = {},
    ) {
        when (val source = artifact.source) {
            is InstallSource.Local -> copyLocal(source, outputs, onBytes)
            else -> copyFile(
                staged ?: throw InstallPipelineException(
                    InstallFailureCode.STORAGE,
                    "Staged artifact ${artifact.name} is missing",
                ),
                outputs,
                onBytes,
            )
        }
    }

    private suspend fun stageRemote(
        source: InstallSource.Remote,
        target: File,
        expectedSize: Long,
        checksum: String,
        onBytes: suspend (Long) -> Unit,
    ) {
        if (!source.url.startsWith("https://", ignoreCase = true)) {
            throw InstallPipelineException(InstallFailureCode.NETWORK, "Only HTTPS package URLs are allowed")
        }
        if (!prepareStagingIdentity(target, source.url, source.headers, expectedSize, checksum)) {
            parallelDownload.clear(target)
            singleDownload.clear(target)
        }
        try {
            stageRemoteAttempt(source, target, expectedSize, checksum, onBytes)
        } catch (_: StaleStagingException) {
            // 暂存与远端不一致：清空重下一次；仍不一致按完整性错误上抛
            singleDownload.clear(target)
            target.delete()
            parallelDownload.clear(target)
            onBytes(0L)
            try {
                stageRemoteAttempt(source, target, expectedSize, checksum, onBytes)
            } catch (_: StaleStagingException) {
                singleDownload.clear(target)
                target.delete()
                throw InstallPipelineException(
                    InstallFailureCode.INTEGRITY,
                    "Checksum mismatch for ${target.name}",
                )
            }
        }
    }

    /** 单连接完成后统一校验文件摘要。 */
    private suspend fun stageRemoteAttempt(
        source: InstallSource.Remote,
        target: File,
        expectedSize: Long,
        checksum: String,
        onBytes: suspend (Long) -> Unit,
    ) {
        if (expectedSize in 1..<target.length()) throw StaleStagingException()
        // 已完整暂存且摘要匹配时可直接复用，避免校验期间取消后整包重下。
        if (expectedSize > 0 && target.isFile && target.length() == expectedSize && checksum.isNotBlank()) {
            val digest = messageDigest(checksum).also { streamThroughDigest(target, it) }
            if (digestMatches(digest, checksum)) {
                parallelDownload.clear(target)
                singleDownload.clear(target)
                onBytes(expectedSize)
                return
            }
            throw StaleStagingException()
        }
        val parallel = preferences.parallelDownloadEnabled()
        if (!parallel) parallelDownload.discardIncomplete(target)
        val parallelCompleted = if (parallel) try {
            parallelDownload.download(
                source.url, source.headers, target, expectedSize,
                preferences.parallelDownloadConnections(), onBytes,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw InstallPipelineException(
                InstallFailureCode.NETWORK, error.message ?: "Parallel download failed", error,
            )
        } else false
        if (parallelCompleted) {
            singleDownload.clear(target)
            if (checksum.isNotBlank()) {
                val digest = messageDigest(checksum).also { streamThroughDigest(target, it) }
                if (!digestMatches(digest, checksum)) throw StaleStagingException()
            }
            return
        }
        val transferred = try {
            singleDownload.download(source.url, source.headers, target, expectedSize, onBytes)
        } catch (error: CancellationException) {
            throw error
        } catch (_: StaleSingleArtifact) {
            throw StaleStagingException()
        } catch (error: Exception) {
            throw InstallPipelineException(InstallFailureCode.NETWORK, error.message ?: "Package download failed", error)
        }
        if (expectedSize > 0L && transferred != expectedSize) throw StaleStagingException()
        if (checksum.isNotBlank()) {
            val digest = messageDigest(checksum).also { streamThroughDigest(target, it) }
            if (!digestMatches(digest, checksum)) throw StaleStagingException()
        }
    }

    /**
     * 增量失败一律降级全量：缺 so、base APK 被 ROM 重打包、协议版本变更在真机上都是常态。
     * 网络/存储类失败不降级——全量同样会失败，且会丢掉已续传的补丁数据。
     */
    private suspend fun stageDelta(
        source: InstallSource.Delta,
        artifact: InstallArtifact,
        target: File,
        patchTarget: File,
        onProgress: suspend (transferred: Long, total: Long) -> Unit,
    ) {
        val baseApk = File(source.baseApkPath)
        if (baseApk.isFile && baseApk.canRead()) {
            // 合成产物已完整（进程重启后恢复）：进度直接记满
            if (isStagedComplete(target, artifact.size, artifact.checksum)) {
                patchTarget.delete()
                parallelDownload.clear(patchTarget)
                onProgress(source.patchSize.coerceAtLeast(0L), source.patchSize)
                return
            }
            val failure = try {
                synthesizeDelta(source, artifact, target, patchTarget, onProgress)
                return
            } catch (error: CancellationException) {
                throw error
            } catch (error: InstallPipelineException) {
                if (error.code != InstallFailureCode.INTEGRITY) throw error
                error
            }
            debugLog("DeltaPatch") { "Falling back to full download for ${artifact.name}: ${failure.message}" }
            deltaFallbacks.emit(artifact.name, failure.message.orEmpty())
        } else {
            debugLog("DeltaPatch") { "Base APK unreadable for ${artifact.name}, downloading full package" }
            deltaFallbacks.emit(artifact.name, "base APK unreadable")
        }
        // 只丢补丁：target 装的是上次降级留下的整包续传进度（合成走 .delta.tmp，不会是半成品）
        patchTarget.delete()
        parallelDownload.clear(patchTarget)
        onProgress(0L, artifact.size)
        stageRemote(source.full, target, artifact.size, artifact.checksum) { bytes ->
            onProgress(bytes, artifact.size)
        }
    }

    private suspend fun synthesizeDelta(
        source: InstallSource.Delta,
        artifact: InstallArtifact,
        target: File,
        patchTarget: File,
        onProgress: suspend (transferred: Long, total: Long) -> Unit,
    ) {
        stageRemote(source.patch, patchTarget, source.patchSize, source.patchChecksum) { bytes ->
            onProgress(bytes, source.patchSize)
        }
        val synthesized = File(target.parentFile, "${target.name}.delta.tmp")
        try {
            DeltaPatchEngine.synthesize(source, patchTarget, synthesized)
            verifyStaged(synthesized, artifact)
            target.delete()
            if (!synthesized.renameTo(target)) {
                throw InstallPipelineException(InstallFailureCode.STORAGE, "Unable to finalize synthesized APK")
            }
        } finally {
            synthesized.delete()
        }
        patchTarget.delete()
    }

    private suspend fun isStagedComplete(target: File, size: Long, checksum: String): Boolean {
        if (size <= 0L || !target.isFile || target.length() != size) return false
        val digest = checksum.takeIf { it.isNotBlank() }?.let(::messageDigest) ?: return true
        streamThroughDigest(target, digest)
        return digestMatches(digest, checksum)
    }

    private suspend fun verifyStaged(file: File, artifact: InstallArtifact) {
        if (artifact.size > 0L && file.length() != artifact.size) {
            throw InstallPipelineException(
                InstallFailureCode.INTEGRITY,
                "Incomplete artifact ${artifact.name}: ${file.length()}/${artifact.size}",
            )
        }
        val digest = artifact.checksum.takeIf { it.isNotBlank() }?.let(::messageDigest) ?: return
        streamThroughDigest(file, digest)
        if (!digestMatches(digest, artifact.checksum)) {
            throw InstallPipelineException(
                InstallFailureCode.INTEGRITY,
                "Checksum mismatch for ${artifact.name}",
            )
        }
    }

    private suspend fun streamThroughDigest(file: File, digest: MessageDigest) {
        try {
            file.inputStream().use { input ->
                val buffer = ByteArray(IO_BUFFER_SIZE)
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
        } catch (error: IOException) {
            throw InstallPipelineException(
                InstallFailureCode.STORAGE,
                error.message ?: "Unable to read staged artifact",
                error,
            )
        }
    }

    private suspend fun copyLocal(
        source: InstallSource.Local,
        outputs: List<OutputStream>,
        onBytes: suspend (Long) -> Unit,
    ) = try {
        packageStore.openInput(source.uri).use { input ->
            val buffer = ByteArray(IO_BUFFER_SIZE)
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                outputs.forEach { it.write(buffer, 0, read) }
                onBytes(read.toLong())
            }
        }
    } catch (error: IOException) {
        throw InstallPipelineException(
            InstallFailureCode.STORAGE,
            error.message ?: "Unable to read saved package",
            error,
        )
    }

    private suspend fun copyFile(
        file: File,
        outputs: List<OutputStream>,
        onBytes: suspend (Long) -> Unit,
    ) = try {
        file.inputStream().use { input ->
            val buffer = ByteArray(IO_BUFFER_SIZE)
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                outputs.forEach { it.write(buffer, 0, read) }
                onBytes(read.toLong())
            }
        }
    } catch (error: IOException) {
        throw InstallPipelineException(
            InstallFailureCode.STORAGE,
            error.message ?: "Unable to stream staged artifact",
            error,
        )
    }

    private fun digestMatches(digest: MessageDigest, checksum: String): Boolean =
        digest.digest().joinToString("") { byte -> "%02x".format(byte) } == checksum.trim().lowercase()

    private fun messageDigest(checksum: String): MessageDigest = MessageDigest.getInstance(
        when (checksum.trim().length) {
            64 -> "SHA-256"
            40 -> "SHA-1"
            else -> "MD5"
        }
    )

    private companion object {
        const val IO_BUFFER_SIZE = 128 * 1024
    }
}
