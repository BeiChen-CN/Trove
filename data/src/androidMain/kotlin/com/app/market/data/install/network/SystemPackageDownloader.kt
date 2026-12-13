package com.app.market.data.install.network

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.app.market.data.download.systemDownloadSource
import com.app.market.data.install.InstallPipelineException
import com.app.market.data.platform.debugLog
import com.app.market.domain.model.install.InstallFailureCode
import com.app.market.domain.model.install.InstallRequest
import com.app.market.domain.repository.FeaturePreferencesRepository
import com.app.market.domain.repository.InstallerPreferencesRepository
import com.app.market.domain.repository.SourceProxyRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 系统任务只写入 DownloadManager 缓存，交付后仍走应用内校验与安装。 */
internal class SystemPackageDownloader(
    context: Context,
    private val installer: InstallerPreferencesRepository,
    private val features: FeaturePreferencesRepository,
    private val proxy: SourceProxyRepository,
) {
    private val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val pending = File(context.noBackupFilesDir, "system-downloads")

    /** 进程被终止后，原任务由下载队列恢复为暂停，清理失去消费者的系统任务。 */
    fun reclaim() {
        pending.listFiles()?.forEach { marker -> marker.name.toLongOrNull()?.let { remove(it, marker) } }
    }

    private fun remove(id: Long, marker: File) {
        try {
            manager.remove(id)
            marker.delete()
        } catch (error: RuntimeException) {
            debugLog("SystemDownload") { "Could not remove job: ${error.javaClass.simpleName}" }
        }
    }

    suspend fun stageIfEligible(
        request: InstallRequest,
        target: File,
        onProgress: suspend (Long, Long) -> Unit,
    ): Boolean {
        if (!installer.systemDownloadEnabled() || target.exists() || File(target.parentFile, "${target.name}.ranges").exists()) return false
        val source = request.systemDownloadSource(proxy.current()) ?: return false
        val expected = request.artifacts.single().size
        // 系统缓存和应用私有暂存文件在移交期间共存，空间不足时直接流式下载。
        if (expected <= 0L || expected > target.parentFile!!.usableSpace / 2L) return false
        val job = DownloadManager.Request(Uri.parse(source.url))
            .setTitle(request.displayName)
            .setAllowedOverMetered(!features.settings.value.onlyUnmeteredDownloads)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
        source.headers.forEach { (key, value) -> if (value.isNotBlank()) job.addRequestHeader(key, value) }
        pending.mkdirs()
        val id = try {
            manager.enqueue(job)
        } catch (error: RuntimeException) {
            // 某些设备禁用了系统下载服务，此时尚未创建系统任务。
            debugLog("SystemDownload") { "Cannot enqueue job: ${error.javaClass.simpleName}" }
            return false
        }
        if (id < 0) return false
        val marker = File(pending, id.toString())
        val temporary = File(target.parentFile, "${target.name}.system")
        try {
            marker.createNewFile()
            val query = DownloadManager.Query().setFilterById(id)
            while (true) {
                currentCoroutineContext().ensureActive()
                val status = manager.query(query)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    fun number(name: String) = cursor.getLong(cursor.getColumnIndexOrThrow(name))
                    val state = number(DownloadManager.COLUMN_STATUS).toInt()
                    if (state == DownloadManager.STATUS_FAILED) throw InstallPipelineException(
                        InstallFailureCode.NETWORK, "DownloadManager failed (${number(DownloadManager.COLUMN_REASON)})",
                    )
                    val total = number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES).takeIf { it > 0 } ?: expected
                    onProgress(number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR).coerceAtLeast(0), total)
                    state
                } ?: throw InstallPipelineException(InstallFailureCode.CANCELLED, "System download removed")
                if (status == DownloadManager.STATUS_SUCCESSFUL) break
                delay(500)
            }
            ParcelFileDescriptor.AutoCloseInputStream(manager.openDownloadedFile(id)).use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                    }
                }
            }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return true
        } finally {
            temporary.delete()
            remove(id, marker)
        }
    }
}
