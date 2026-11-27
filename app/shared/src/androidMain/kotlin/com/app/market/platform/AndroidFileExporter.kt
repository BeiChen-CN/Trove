package com.app.market.platform

import android.content.Context
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 通过系统「保存到」选择器把本地文件另存一份；启动器须由 Activity 注册。 */
class AndroidFileExporter {
    private var launcher: ActivityResultLauncher<String>? = null
    private var pending: CompletableDeferred<Uri?>? = null

    fun register(launcher: ActivityResultLauncher<String>) {
        this.launcher = launcher
    }

    fun unregister(launcher: ActivityResultLauncher<String>) {
        if (this.launcher === launcher) this.launcher = null
    }

    fun dispatch(target: Uri?) {
        pending?.complete(target)
        pending = null
    }

    suspend fun export(context: Context, sourceUri: String, suggestedName: String): Boolean {
        val target = selectTarget(suggestedName) ?: return false
        return withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                resolver.openInputStream(Uri.parse(sourceUri))?.use { input ->
                    resolver.openOutputStream(target, "wt")?.use { output -> input.copyTo(output) }
                }
                true
            }.getOrDefault(false)
        }
    }

    private suspend fun selectTarget(suggestedName: String): Uri? {
        val current = launcher ?: return null
        val result = CompletableDeferred<Uri?>()
        pending = result
        if (!runCatching { current.launch(suggestedName) }.isSuccess) {
            pending = null
            return null
        }
        return result.await()
    }
}
