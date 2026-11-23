package com.app.market.data.install.backend

import android.content.Context
import android.content.pm.PackageManager
import com.app.market.data.install.InstallPipelineException
import com.app.market.domain.model.install.InstallFailureCode
import com.app.market.domain.model.installer.InstallerMode
import com.rosan.dhizuku.api.Dhizuku
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class DhizukuInstallerBackend(
    private val context: Context,
    private val factory: PrivilegedPackageInstallerFactory,
) : InstallerBackend {
    override val mode: InstallerMode = InstallerMode.DHIZUKU
    private val permissionMutex = Mutex()

    override suspend fun open(): PackageInstallerAccess {
        val owner = permissionMutex.withLock {
            val currentOwner = serviceCall {
                check(Dhizuku.init(context.applicationContext))
                Dhizuku.getOwnerPackageName()
            }
            if (!serviceCall { Dhizuku.isPermissionGranted() }) requestPermission()
            serviceCall {
                check(Dhizuku.init(context.applicationContext) && Dhizuku.getOwnerPackageName() == currentOwner)
            }
            if (!serviceCall { Dhizuku.isPermissionGranted() }) throw permissionDenied()
            currentOwner
        }
        return serviceCall { factory.create(Dhizuku::binderWrapper, owner) }
    }

    private suspend fun requestPermission() {
        val result = CompletableDeferred<Int>()
        withContext(Dispatchers.Main) {
            serviceCall {
                Dhizuku.requestPermission(object : DhizukuRequestPermissionListener() {
                    override fun onRequestPermission(grantResult: Int) {
                        result.complete(grantResult)
                    }
                })
            }
        }
        val grant = withTimeoutOrNull(20_000L) { result.await() }
        if (grant != PackageManager.PERMISSION_GRANTED) throw permissionDenied()
    }

    private inline fun <T> serviceCall(block: () -> T): T = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        throw InstallPipelineException(
            InstallFailureCode.DHIZUKU_UNAVAILABLE,
            "Dhizuku is unavailable. Activate its device or profile owner service and retry.",
            error,
        )
    }

    private fun permissionDenied() = InstallPipelineException(
        InstallFailureCode.DHIZUKU_PERMISSION_DENIED,
        "Dhizuku permission was not granted. Authorize Trove in Dhizuku and retry.",
    )
}
