package com.app.market.platform

import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.Dialog
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

class DesktopUiPlatform : UiPlatform {
    override val packageInstallationSupported: Boolean = false

    private var lastClipboardText: String? = null

    override suspend fun readNewClipboardText(): String? {
        val text = runCatching {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                clipboard.getData(DataFlavor.stringFlavor) as? String
            } else {
                null
            }
        }.getOrNull() ?: return null
        if (text == lastClipboardText) return null
        lastClipboardText = text
        return text
    }

    override fun shareText(text: String): ShareResult = runCatching {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        lastClipboardText = text
        ShareResult.Copied
    }.getOrDefault(ShareResult.Failed)

    override fun showToast(message: String) {
        println("[toast] $message")
    }

    override fun openAppSettings(): Boolean = false

    override fun openUnknownSourcesSettings(): Boolean = false

    override fun requestInstalledAppsPermission(onResult: (Boolean) -> Unit): Boolean = false

    override fun requestPostNotificationsPermission(onResult: () -> Unit): Boolean {
        onResult()
        return true
    }

    override suspend fun saveImageToPictures(url: String, fileName: String): ImageSaveResult =
        ImageSaveResult.Unsupported

    override suspend fun exportFile(sourceUri: String, suggestedName: String): Boolean {
        val source = runCatching { File(sourceUri.removePrefix("file://")) }.getOrNull()
            ?.takeIf { it.isFile } ?: return false
        val target = withContext(Dispatchers.Swing) {
            val window = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
            val dialog = when (window) {
                is Dialog -> FileDialog(window, suggestedName, FileDialog.SAVE)
                is Frame -> FileDialog(window, suggestedName, FileDialog.SAVE)
                else -> FileDialog(null as Frame?, suggestedName, FileDialog.SAVE)
            }
            try {
                dialog.file = suggestedName
                if (dialog.isVisible != true) dialog.isVisible = true
                dialog.files.firstOrNull()
            } finally {
                dialog.dispose()
            }
        } ?: return false
        return withContext(Dispatchers.IO) {
            runCatching { source.copyTo(target, overwrite = true); true }.getOrDefault(false)
        }
    }
}
