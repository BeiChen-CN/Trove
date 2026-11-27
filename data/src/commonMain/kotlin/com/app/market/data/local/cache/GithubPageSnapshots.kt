package com.app.market.data.local.cache

import com.app.market.domain.model.market.GithubReadme
import com.app.market.domain.model.market.GithubApkAsset
import com.app.market.domain.model.market.GithubRelease
import com.app.market.domain.model.market.GithubReleasePage
import kotlinx.serialization.Serializable

@Serializable
internal data class GithubReadmeSnapshot(private val markdown: String, private val htmlUrl: String) {
    constructor(readme: GithubReadme) : this(readme.markdown, readme.htmlUrl)
    fun restore() = GithubReadme(markdown, htmlUrl)
}

@Serializable
@ConsistentCopyVisibility
internal data class GithubReleasePageSnapshot private constructor(
    private val releases: List<GithubReleaseSnapshot>,
    private val nextPage: Int?,
) {
    constructor(page: GithubReleasePage) : this(page.releases.map(::GithubReleaseSnapshot), page.nextPage)
    fun restore() = GithubReleasePage(releases.map { it.restore() }, nextPage)
}

@Serializable
private data class GithubReleaseSnapshot(
    val id: Long,
    val tagName: String,
    val name: String,
    val notes: String,
    val publishedAt: String,
    val htmlUrl: String,
    val prerelease: Boolean,
    val hasApk: Boolean,
    val apkAssets: List<GithubApkAssetSnapshot> = emptyList(),
) {
    constructor(release: GithubRelease) : this(
        release.id, release.tagName, release.name, release.notes, release.publishedAt,
        release.htmlUrl, release.prerelease, release.hasApk,
        release.apkAssets.map { GithubApkAssetSnapshot(it.name, it.size) },
    )

    fun restore() = GithubRelease(id, tagName, name, notes, publishedAt, htmlUrl, prerelease, hasApk,
        apkAssets.map { GithubApkAsset(it.name, it.size) })
}

@Serializable
private data class GithubApkAssetSnapshot(val name: String, val size: Long)
