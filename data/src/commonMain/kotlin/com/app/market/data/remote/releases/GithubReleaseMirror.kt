package com.app.market.data.remote.releases

import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.store.GithubReleaseMirrorKey
import com.app.market.domain.repository.isValidGithubReleaseMirror

/** 镜像服务接收原始公开资源 URL，令牌与其他请求地址不参与映射。 */
internal class GithubReleaseMirror(private val preferences: PreferencesDataSource) {
    suspend fun map(url: String): String = mapGithubReleaseAsset(url, preferences.read(GithubReleaseMirrorKey).orEmpty())
}

internal fun mapGithubReleaseAsset(url: String, mirror: String): String {
    if (mirror.isEmpty() || !isValidGithubReleaseMirror(mirror)) return url
    // 明确排除用户信息、查询参数及片段，避免把凭据交给镜像服务。
    if (!Regex("^https://github\\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/releases/download/[^/?#@]+/[^/?#@]+$").matches(url)) return url
    return mirror.trimEnd('/') + "/" + url
}
