package com.app.market.domain.model.market

data class GithubReadme(val markdown: String, val htmlUrl: String)

data class GithubReleasePage(val releases: List<GithubRelease>, val nextPage: Int?)

data class GithubRelease(
    val id: Long,
    val tagName: String,
    val name: String,
    val notes: String,
    val publishedAt: String,
    val htmlUrl: String,
    val prerelease: Boolean,
    val hasApk: Boolean,
)
