package com.app.market.data.install.storage

import android.content.Context
import android.system.Os
import android.system.OsConstants
import com.app.market.data.install.InstallPipelineException
import com.app.market.domain.model.install.InstallFailureCode
import java.io.File

/** 断点续传暂存区：按任务 id 存放下载数据与进度。 */
internal class ArtifactStagingStore(private val context: Context) {
    private val root: File get() = File(context.filesDir, STAGING_DIRECTORY)

    /** 空间不足要在下载前失败；保存副本时按同卷额外预留一份。 */
    fun ensureSpaceFor(
        taskId: String,
        requiredBytes: Long,
        remoteArtifacts: List<Triple<Int, String, Long>>,
        reserveSavedCopy: Boolean,
    ) {
        if (requiredBytes <= 0L) return
        val taskDirectory = File(root, sanitize(taskId))
        val allocated = remoteArtifacts.fold(0L) { total, (index, name, size) ->
            val target = File(taskDirectory, "${index}_${sanitize(name)}")
            val rangeData = File(taskDirectory, "${target.name}.ranges/data.tmp")
            // 同一产物可能同时残留两个文件，只抵扣其中较大的一份。
            val credit = maxOf(allocatedBytes(target), allocatedBytes(rangeData)).coerceAtMost(size.coerceAtLeast(0L))
            addStagingBytes(total, credit)
        }
        val needed = stagingSpaceNeeded(requiredBytes, allocated, reserveSavedCopy)
        val usable = runCatching { context.filesDir.usableSpace }.getOrDefault(0L)
        if (needed == Long.MAX_VALUE || usable < needed) {
            throw InstallPipelineException(
                InstallFailureCode.STORAGE,
                "存储空间不足：还需 ${needed / 1024 / 1024} MB，可用 ${usable / 1024 / 1024} MB",
            )
        }
    }

    private fun allocatedBytes(file: File): Long = runCatching {
        val stat = Os.lstat(file.path)
        if (OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink == 1L) {
            allocatedStagingBytes(stat.st_blocks, stat.st_size)
        } else 0L
    }.getOrDefault(0L)

    fun artifactFile(taskId: String, index: Int, name: String): File =
        File(directory(taskId), "${index}_${sanitize(name)}")

    fun patchFile(taskId: String, index: Int): File =
        File(directory(taskId), "${index}_patch.bin")

    fun clear(taskId: String) {
        File(root, sanitize(taskId)).deleteRecursively()
    }

    fun retainOnly(taskIds: Collection<String>) {
        val keep = taskIds.mapTo(mutableSetOf(), ::sanitize)
        root.listFiles()?.forEach { entry ->
            if (entry.name !in keep) entry.deleteRecursively()
        }
    }

    private fun directory(taskId: String): File =
        File(root, sanitize(taskId)).apply { mkdirs() }

    private fun sanitize(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "task" }

    private companion object {
        const val STAGING_DIRECTORY = "download_staging"
    }
}
