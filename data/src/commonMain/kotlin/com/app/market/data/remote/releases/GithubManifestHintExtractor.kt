package com.app.market.data.remote.releases

import com.app.market.domain.model.market.AppSource

private val ExplicitRepoKeys = listOf(
    "github_repo",
    "com.github.repo",
    "app_github_repo",
    "source_repo",
    "repo",
    "repository",
)

private val UrlHintKeys = listOf(
    "github_url",
    "source_url",
    "source",
    "homepage",
    "update_url",
)

private val OwnerRepoLiteralRegex = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})/[A-Za-z0-9_.-]{1,100}$")
private val GithubUrlRegex = Regex("""(?:https?://)?(?:www\.)?github\.com/([A-Za-z0-9](?:[A-Za-z0-9-]{0,38}))/([A-Za-z0-9_.-]{1,100})(?:[/?#\s]|$)""", RegexOption.IGNORE_CASE)
private val ReservedOwners = setOf(
    "about", "apps", "collections", "enterprise", "events", "explore", "features",
    "issues", "login", "marketplace", "notifications", "orgs", "pricing", "pulls",
    "readme", "security", "settings", "signup", "site", "sponsors", "team", "topics", "trending",
)

/**
 * 从应用 AndroidManifest `<meta-data>` 中提取候选 GitHub 仓库规范地址。
 *
 * 优先检查明确的 `owner/repo` 键与常见源码 URL 键，最后兜底扫描其余字符串值。
 */
internal fun extractGithubRepoHint(metaData: Map<String, String>): String? {
    if (metaData.isEmpty()) return null
    val normalized = metaData.entries.associate { (k, v) -> k.lowercase() to v.trim() }

    for (key in ExplicitRepoKeys) {
        val raw = normalized[key]?.takeIf { it.isNotEmpty() } ?: continue
        parseOwnerRepoLiteral(raw)?.let { return it }
        parseGithubUrlHint(raw)?.let { return it }
    }
    for (key in UrlHintKeys) {
        val raw = normalized[key]?.takeIf { it.isNotEmpty() } ?: continue
        parseGithubUrlHint(raw)?.let { return it }
    }
    for ((key, raw) in normalized) {
        if (key in ExplicitRepoKeys || key in UrlHintKeys || raw.isEmpty()) continue
        if (!raw.contains("github.com/", ignoreCase = true)) continue
        parseGithubUrlHint(raw)?.let { return it }
    }
    return null
}

private fun parseOwnerRepoLiteral(raw: String): String? {
    val cleaned = raw.trim().removeSurrounding("\"").trimEnd('/')
    if (!OwnerRepoLiteralRegex.matches(cleaned)) return null
    val owner = cleaned.substringBefore('/')
    val repo = cleaned.substringAfter('/').stripGitSuffix()
    return canonicalGithubUrl(owner, repo)
}

private fun parseGithubUrlHint(raw: String): String? {
    val cleaned = raw.trim().removeSurrounding("\"")
    val match = GithubUrlRegex.find(cleaned) ?: return null
    val owner = match.groupValues[1]
    val repo = match.groupValues[2].trimEnd('.', ',', ';', ')', ']').stripGitSuffix()
    return canonicalGithubUrl(owner, repo)
}

private fun String.stripGitSuffix(): String =
    if (endsWith(".git", ignoreCase = true)) dropLast(4) else this

private fun canonicalGithubUrl(owner: String, repo: String): String? {
    if (owner.lowercase() in ReservedOwners || repo.isBlank() || repo == "." || repo == "..") return null
    return parseReleaseRepository(AppSource.GITHUB, "https://github.com/$owner/$repo")?.link
}
