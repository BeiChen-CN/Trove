package com.app.market.data.repository

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.app.market.data.remote.releases.extractGithubRepoHint
import com.app.market.domain.repository.InstalledRepoHintsRepository
import com.app.market.domain.repository.SuggestedReleaseAssociation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 按包懒扫描已安装用户应用的 manifest meta-data，避免批量加载触发 TransactionTooLargeException。 */
internal class AndroidInstalledRepoHintsRepository(
    private val context: Context,
) : InstalledRepoHintsRepository {
    override val supported: Boolean = true

    override suspend fun discover(): List<SuggestedReleaseAssociation> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val packages = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }
        }.getOrElse { return@withContext emptyList() }

        packages.mapNotNull { pkg ->
            val packageName = pkg.packageName
            if (packageName.isBlank() || packageName == context.packageName) return@mapNotNull null
            val appInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
                }
            }.getOrNull() ?: return@mapNotNull null
            if ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0) return@mapNotNull null
            val bundle = appInfo.metaData ?: return@mapNotNull null
            val strings = buildMap {
                for (key in bundle.keySet()) {
                    @Suppress("DEPRECATION")
                    val value = bundle.get(key) as? String ?: continue
                    put(key, value)
                }
            }
            val repository = extractGithubRepoHint(strings) ?: return@mapNotNull null
            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrDefault(packageName).ifBlank { packageName }
            SuggestedReleaseAssociation(
                packageName = packageName,
                displayName = label,
                repository = repository,
            )
        }.sortedBy { it.displayName.lowercase() }
    }
}
