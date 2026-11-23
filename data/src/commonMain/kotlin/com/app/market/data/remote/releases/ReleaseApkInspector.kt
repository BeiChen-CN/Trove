package com.app.market.data.remote.releases

internal data class ReleaseApkIdentity(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val size: Long,
    /** null 表示未核验 ZIP 目录，空集合表示无原生库。 */
    val nativeAbis: Set<String>? = null,
    val isSplit: Boolean = false,
)

internal interface ReleaseApkInspector {
    suspend fun inspect(url: String, size: Long = 0L): ReleaseApkIdentity
    suspend fun inspectWithAbis(url: String, size: Long): ReleaseApkIdentity = inspect(url, size)
}
