package com.app.market.data.remote.releases

import com.app.market.data.remote.fdroid.fdjArray
import com.app.market.data.remote.fdroid.fdjLong
import com.app.market.data.remote.fdroid.fdjObject
import com.app.market.data.remote.fdroid.fdjString
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppSource
import com.app.market.domain.model.market.GithubReadme
import com.app.market.domain.model.market.GithubRelease
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.decodeURLPart
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlin.io.encoding.Base64

@Serializable
internal data class ReleaseRepositoryRef(val source: AppSource, val path: String) {
    val link: String get() = "https://${if (source == AppSource.GITHUB) "github.com" else "gitlab.com"}/$path"
}

internal data class ReleaseAsset(val name: String, val url: String, val size: Long, val sha256: String = "")
internal data class RepositoryRelease(
    val ref: ReleaseRepositoryRef, val description: String, val notes: String,
    val icon: String, val assets: List<ReleaseAsset>,
    val anonymousGithub: Boolean,
)

internal data class GithubReleaseEntry(val release: GithubRelease, val assets: List<ReleaseAsset>)

internal data class GithubReleaseEntries(val entries: List<GithubReleaseEntry>, val nextPage: Int?)

internal data class GithubPageResponse<out T>(val content: T, val anonymous: Boolean)

internal class ReleaseApi(
    private val client: HttpClient,
    /** 已登录的 GitHub 令牌；为空表示匿名访问（60 次/小时）。 */
    private val tokens: GithubTokenHolder = GithubTokenHolder(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** 用令牌换取 GitHub 登录名，令牌无效时抛出 [MarketException]。 */
    suspend fun viewerLogin(token: String): String {
        val response = client.get("$GITHUB_API/user") {
            header(HttpHeaders.UserAgent, "Trove")
            header(HttpHeaders.Accept, "application/vnd.github+json")
            header(HttpHeaders.Authorization, "Bearer ${token.trim()}")
        }
        if (response.status.value == 401) throw MarketException("GitHub 令牌无效或已过期")
        if (response.status.value !in 200..299) throw MarketException("GitHub 登录失败：HTTP ${response.status.value}")
        val login = json.parseToJsonElement(response.bodyAsText()).fdjString("login").trim()
        if (login.isEmpty()) throw MarketException("GitHub 未返回登录名")
        return login
    }

    /** 查询令牌的剩余额度，用于设置页提示；查询失败返回 null。 */
    suspend fun rateLimit(token: String): Pair<Int, Int>? {
        val response = runCatching {
            client.get("$GITHUB_API/rate_limit") {
                header(HttpHeaders.UserAgent, "Trove")
                header(HttpHeaders.Accept, "application/vnd.github+json")
                if (token.isNotBlank()) header(HttpHeaders.Authorization, "Bearer ${token.trim()}")
            }
        }.getOrNull() ?: return null
        if (response.status.value !in 200..299) return null
        val root = runCatching { json.parseToJsonElement(response.bodyAsText()) }.getOrNull() ?: return null
        val core = root.fdjObject("resources").fdjObject("core")
        return core.fdjLong("remaining").toInt() to core.fdjLong("limit").toInt()
    }

    suspend fun search(source: AppSource, keyword: String, page: Int): Pair<List<ReleaseRepositoryRef>, Boolean> {
        val root = if (source == AppSource.GITHUB) {
            get("https://api.github.com/search/repositories") {
                parameter("q", "$keyword android"); parameter("per_page", PAGE_SIZE); parameter("page", page + 1)
            }
        } else {
            get("https://gitlab.com/api/v4/projects") {
                parameter("search", keyword); parameter("simple", "true"); parameter("visibility", "public")
                parameter("order_by", "star_count"); parameter("sort", "desc")
                parameter("per_page", PAGE_SIZE); parameter("page", page + 1)
            }
        }
        val entries = if (source == AppSource.GITHUB) root.fdjArray("items").orEmpty() else (root as? JsonArray).orEmpty()
        val refs = entries.mapNotNull {
            parseReleaseRepository(source, if (source == AppSource.GITHUB) it.fdjString("html_url") else it.fdjString("web_url"))
        }
        val hasMore = if (source == AppSource.GITHUB) (page + 1) * PAGE_SIZE < root.fdjLong("total_count")
            else entries.size >= PAGE_SIZE
        return refs to hasMore
    }

    suspend fun githubReadme(ref: ReleaseRepositoryRef): GithubPageResponse<GithubReadme>? {
        val token = tokens.token.trim()
        val endpoint = "$GITHUB_API/repos/${ref.path}/readme"
        val response = getResponse(endpoint, GITHUB_JSON, token) ?: return null
        val entry = json.parseToJsonElement(response.bodyAsText())
        val htmlUrl = githubWebUrl(entry.fdjString("html_url")) ?: ref.link
        val anonymous = token.isEmpty() && response.isAnonymousGithubRequest()
        return when (entry.fdjString("encoding")) {
            "base64" -> {
                val markdown = try {
                    Base64.decode(entry.fdjString("content").filterNot(Char::isWhitespace)).decodeToString()
                } catch (error: IllegalArgumentException) {
                    throw MarketException("GitHub README 内容格式无效", error)
                }
                GithubPageResponse(GithubReadme(markdown, htmlUrl), anonymous)
            }
            "none" -> {
                val raw = getResponse(endpoint, GITHUB_RAW, token) ?: return null
                GithubPageResponse(GithubReadme(raw.bodyAsText(), htmlUrl), anonymous && raw.isAnonymousGithubRequest())
            }
            else -> throw MarketException("GitHub README 内容格式无效")
        }
    }

    suspend fun githubReleases(ref: ReleaseRepositoryRef, page: Int): GithubPageResponse<GithubReleaseEntries> {
        require(page in 0 until Int.MAX_VALUE - 1)
        val token = tokens.token.trim()
        val response = getResponse("$GITHUB_API/repos/${ref.path}/releases", GITHUB_JSON, token) {
            parameter("per_page", GITHUB_HISTORY_PAGE_SIZE)
            parameter("page", page + 1)
        } ?: throw MarketException("GitHub 仓库已失效，请重新搜索")
        val entries = json.parseToJsonElement(response.bodyAsText()) as? JsonArray
            ?: throw MarketException("GitHub 发布列表格式无效")
        val nextPage = (page + 1).takeIf {
            response.headers.getAll(HttpHeaders.Link).orEmpty().any(GITHUB_NEXT_LINK::containsMatchIn)
        }
        return GithubPageResponse(
            GithubReleaseEntries(entries.mapNotNull { githubReleaseEntry(ref, it) }, nextPage),
            token.isEmpty() && response.isAnonymousGithubRequest(),
        )
    }

    private fun HttpResponse.isAnonymousGithubRequest(): Boolean =
        request.url.host.equals("api.github.com", ignoreCase = true) &&
            request.headers[HttpHeaders.Authorization] == null && request.headers[HttpHeaders.Cookie] == null

    suspend fun githubRelease(ref: ReleaseRepositoryRef, id: Long): GithubReleaseEntry? {
        require(id > 0)
        val response = getResponse("$GITHUB_API/repos/${ref.path}/releases/$id", GITHUB_JSON) ?: return null
        return githubReleaseEntry(ref, json.parseToJsonElement(response.bodyAsText()))
    }

    suspend fun latestGithubRelease(ref: ReleaseRepositoryRef): GithubReleaseEntry? {
        val response = getResponse("$GITHUB_API/repos/${ref.path}/releases/latest", GITHUB_JSON) ?: return null
        return githubReleaseEntry(ref, json.parseToJsonElement(response.bodyAsText()))
    }

    internal data class RepositoryState(val archived: Boolean, val currentPath: String)

    /** 仓库是否归档，以及改名或迁移后的实际路径；404 返回 null。 */
    suspend fun repositoryState(ref: ReleaseRepositoryRef): RepositoryState? {
        val project = if (ref.source == AppSource.GITHUB) "https://api.github.com/repos/${ref.path}"
            else "https://gitlab.com/api/v4/projects/${ref.path.encodeURLParameter()}"
        val token = if (ref.source == AppSource.GITHUB) tokens.token.trim() else ""
        var response = client.get(project) {
            header(HttpHeaders.UserAgent, "Trove")
            header(HttpHeaders.Accept, GITHUB_JSON)
            if (token.isNotBlank()) header(HttpHeaders.Authorization, "Bearer ${token.trim()}")
        }
        when (response.status.value) {
            404 -> return null
            401 -> throw MarketException(if (token.isNotBlank()) "GitHub 令牌已失效，请在设置中重新登录" else "GitHub 拒绝了匿名请求，请在设置中登录 GitHub")
            429, 403 -> throw MarketException("来源 API 请求次数已达上限，请在设置中登录 GitHub 以提升额度")
        }
        if (response.status.value in setOf(301, 302, 307, 308)) {
            // GitHub 把改名后的仓库重定向到按 id 查询的地址；只跟随同一 API 主机，避免把令牌发往别处。
            val location = response.headers[HttpHeaders.Location] ?: return null
            val host = runCatching { Url(location).host }.getOrNull()
            if (host != "api.github.com" && host != "gitlab.com") return null
            response = client.get(location) {
                header(HttpHeaders.UserAgent, "Trove")
                header(HttpHeaders.Accept, GITHUB_JSON)
                if (token.isNotBlank() && host == "api.github.com") header(HttpHeaders.Authorization, "Bearer ${token.trim()}")
            }
            when (response.status.value) {
                404 -> return null
                401, 429, 403 -> throw MarketException("来源 API 请求次数已达上限或登录已失效，请稍后重试或在设置中重新登录 GitHub")
            }
        }
        if (response.status.value !in 200..299) throw MarketException("来源请求失败：HTTP ${response.status.value}")
        val metadata = json.parseToJsonElement(response.bodyAsText())
        // 重定向或改名后，元数据里的 full_name 才是仓库当前的路径。
        val currentPath = parseReleaseRepository(ref.source, "https://github.com/${metadata.fdjString("full_name")}")?.path
            ?: ref.path
        return RepositoryState(metadata.fdjString("archived") == "true", currentPath)
    }

    suspend fun latest(ref: ReleaseRepositoryRef, includePrereleases: Boolean = false): RepositoryRelease? {
        val project = if (ref.source == AppSource.GITHUB) "https://api.github.com/repos/${ref.path}"
            else "https://gitlab.com/api/v4/projects/${ref.path.encodeURLParameter()}"
        val token = if (ref.source == AppSource.GITHUB) tokens.token.trim() else ""
        val projectResponse = getResponse(project, token = token) ?: return null
        val metadata = json.parseToJsonElement(projectResponse.bodyAsText())
        var anonymousGithub = ref.source == AppSource.GITHUB && token.isEmpty() &&
            projectResponse.isAnonymousGithubRequest() && metadata.fdjString("private") != "true"
        var page = 1
        var release: JsonElement? = null
        while (release == null) {
            val response = getResponse("$project/releases", token = token) {
                parameter("per_page", RELEASE_PAGE_SIZE); parameter("page", page)
            } ?: return null
            anonymousGithub = anonymousGithub && response.isAnonymousGithubRequest()
            val releases = json.parseToJsonElement(response.bodyAsText()) as? JsonArray ?: return null
            release = releases.firstOrNull {
                if (ref.source == AppSource.GITHUB) {
                    it.fdjString("draft") != "true" &&
                        (includePrereleases || it.fdjString("prerelease") != "true") && githubAssets(it).isNotEmpty()
                } else {
                    it.fdjString("upcoming_release") != "true" && gitlabAssets(it).isNotEmpty() &&
                        (includePrereleases || !GITLAB_PRERELEASE_TAG.containsMatchIn(it.fdjString("tag_name")))
                }
            }
            if (release == null && releases.size < RELEASE_PAGE_SIZE) return null
            page++
        }
        return RepositoryRelease(
            ref = ref, description = metadata.fdjString("description"),
            notes = release.fdjString(if (ref.source == AppSource.GITHUB) "body" else "description"),
            icon = if (ref.source == AppSource.GITHUB) metadata.fdjObject("owner").fdjString("avatar_url") else metadata.fdjString("avatar_url"),
            assets = if (ref.source == AppSource.GITHUB) githubAssets(release) else gitlabAssets(release),
            anonymousGithub = anonymousGithub,
        )
    }

    private suspend fun get(url: String, configure: HttpRequestBuilder.() -> Unit = {}): JsonElement? =
        getResponse(url, configure = configure)?.let { json.parseToJsonElement(it.bodyAsText()) }

    private suspend fun getResponse(
        url: String,
        accept: String = "application/json",
        // GitHub README 的两次请求显式传入同一份快照。
        token: String = if (url.startsWith("$GITHUB_API/")) tokens.token else "",
        configure: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse? {
        val response = client.get(url) {
            header(HttpHeaders.UserAgent, "Trove")
            header(HttpHeaders.Accept, accept)
            if (token.isNotBlank()) header(HttpHeaders.Authorization, "Bearer ${token.trim()}")
            configure()
        }
        if (response.status.value == 404) return null
        if (response.status.value == 401) {
            throw MarketException(
                if (token.isNotBlank()) "GitHub 令牌已失效，请在设置中重新登录"
                else "GitHub 拒绝了匿名请求，请在设置中登录 GitHub",
            )
        }
        if (response.status.value == 429 || response.status.value == 403 && response.headers["X-RateLimit-Remaining"] == "0") {
            val hint = if (token.isNotBlank()) "当前令牌额度已用尽，请稍后重试" else "请在设置中登录 GitHub 以提升额度"
            throw MarketException("来源 API 请求次数已达上限，$hint")
        }
        if (response.status.value !in 200..299) throw MarketException("来源请求失败：HTTP ${response.status.value}")
        return response
    }

    private fun githubReleaseEntry(ref: ReleaseRepositoryRef, entry: JsonElement): GithubReleaseEntry? {
        val id = entry.fdjLong("id")
        val tag = entry.fdjString("tag_name")
        if (id <= 0 || tag.isBlank() || entry.fdjString("draft") == "true") return null
        val assets = githubAssets(entry).filter { asset ->
            val url = githubWebUrl(asset.url)?.let(::Url) ?: return@filter false
            val path = runCatching { url.encodedPath.decodeURLPart() }.getOrNull() ?: return@filter false
            val repositoryPath = "/${ref.path}"
            path.take(repositoryPath.length).equals(repositoryPath, ignoreCase = true) &&
                path.drop(repositoryPath.length) == "/releases/download/$tag/${asset.name}" &&
                asset.name.none { it == '/' || it == '\\' }
        }
        val release = GithubRelease(
            id = id,
            tagName = tag,
            name = entry.fdjString("name").ifBlank { tag },
            notes = entry.fdjString("body"),
            publishedAt = entry.fdjString("published_at"),
            htmlUrl = githubWebUrl(entry.fdjString("html_url")) ?: "${ref.link}/releases",
            prerelease = entry.fdjString("prerelease") == "true",
            hasApk = assets.isNotEmpty(),
        )
        return GithubReleaseEntry(release, assets)
    }

    private fun githubWebUrl(value: String): String? {
        val url = runCatching { Url(value) }.getOrNull() ?: return null
        return value.takeIf {
            value.startsWith("https://", ignoreCase = true) && url.protocol.name == "https" &&
                url.host.equals("github.com", ignoreCase = true) && url.port == 443 &&
                url.user.isNullOrEmpty() && url.password.isNullOrEmpty()
        }
    }

    private companion object {
        const val PAGE_SIZE = 8
        const val GITHUB_HISTORY_PAGE_SIZE = 20
        const val GITHUB_JSON = "application/vnd.github+json"
        const val GITHUB_RAW = "application/vnd.github.raw+json"
        val GITHUB_NEXT_LINK = Regex("<[^>]+>\\s*;\\s*rel=\"next\"")
        const val RELEASE_PAGE_SIZE = 100
        val GITLAB_PRERELEASE_TAG = Regex("(?i)(alpha|beta|rc|nightly|snapshot)([._-]?\\d*)?(?:\\+[0-9a-z.-]+)?$")
        const val GITHUB_API = "https://api.github.com"
    }
}

internal fun parseReleaseRepository(source: AppSource, input: String): ReleaseRepositoryRef? {
    if (source != AppSource.GITHUB && source != AppSource.GITLAB) return null
    val host = if (source == AppSource.GITHUB) "github.com" else "gitlab.com"
    val candidate = input.trim()
    val path = if (candidate.startsWith("https://", true)) {
        val url = runCatching { Url(candidate) }.getOrNull() ?: return null
        if (!url.host.equals(host, true) || url.port != 443 || !url.user.isNullOrEmpty() || !url.password.isNullOrEmpty()) return null
        url.encodedPath.trim('/')
    } else {
        if (candidate.contains("://") || candidate.startsWith('/')) return null
        candidate.removePrefix("$host/").trim('/')
    }
    var parts = path.split('/').takeWhile { it != "-" }
    if (source == AppSource.GITHUB) parts = parts.take(2)
    if (parts.size < 2) return null
    parts = parts.dropLast(1) + parts.last().removeSuffix(".git")
    if (parts.any { !Regex("[A-Za-z0-9_][A-Za-z0-9_.-]*").matches(it) || it == "." || it == ".." }) return null
    return ReleaseRepositoryRef(source, parts.joinToString("/"))
}

internal fun githubAssets(release: JsonElement): List<ReleaseAsset> = release.fdjArray("assets").orEmpty().mapNotNull {
    val name = it.fdjString("name")
    val url = it.fdjString("browser_download_url")
    if (!name.endsWith(".apk", true) || !isPublicAssetUrl(url) || it.fdjString("state", "uploaded") != "uploaded") return@mapNotNull null
    val digest = it.fdjString("digest").removePrefix("sha256:")
    ReleaseAsset(name, url, it.fdjLong("size"), digest.takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }.orEmpty())
}

internal fun gitlabAssets(release: JsonElement): List<ReleaseAsset> = release.fdjObject("assets").fdjArray("links").orEmpty().mapNotNull {
    val url = it.fdjString("direct_asset_url").ifBlank { it.fdjString("url") }
    val name = it.fdjString("name").takeIf { it.endsWith(".apk", true) }
        ?: runCatching { Url(url).encodedPath.substringAfterLast('/') }.getOrNull().orEmpty()
    if (!name.endsWith(".apk", true) || !isPublicAssetUrl(url)) return@mapNotNull null
    ReleaseAsset(name, url, 0L)
}

private fun isPublicAssetUrl(value: String): Boolean = runCatching {
    val url = Url(value)
    url.protocol.name == "https" && url.user.isNullOrEmpty() && url.password.isNullOrEmpty() && url.host.isNotBlank()
}.getOrDefault(false)
