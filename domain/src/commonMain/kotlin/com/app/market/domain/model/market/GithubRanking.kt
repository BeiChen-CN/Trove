package com.app.market.domain.model.market

/** GitHub 仓库条目。安装包和应用身份在进入详情时解析。 */
data class GithubRankingEntry(
    val repository: String,
    val name: String,
    val iconUrl: String,
    val stars: Long,
) {
    val repoUrl: String get() = "https://github.com/$repository"
}

data class GithubRankingPage(val items: List<GithubRankingEntry>, val hasMore: Boolean)
