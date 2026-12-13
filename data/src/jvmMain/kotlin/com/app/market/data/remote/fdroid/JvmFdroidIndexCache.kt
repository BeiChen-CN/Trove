package com.app.market.data.remote.fdroid

import com.app.market.data.platform.ProxySource
import com.app.market.domain.exception.MarketException
import io.ktor.client.HttpClient
import io.ktor.client.plugins.retry
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** entry.json 顶层元数据：判定本地索引缓存是否仍与远端一致。 */
internal data class FdroidEntryJson(
    val timestamp: Long,
    val maxAge: Int,
    val index: FdroidIndexAsset,
    val numPackages: Int,
)

/**
 * [FdroidIndexCache] 的 JVM 实现（Android 与桌面共用，位于 jvmMain）。
 *
 * 同步流程：entry.json 判定新鲜度 -> 下载 index-v2（gzip 传输约 20MB）->
 * 流式解压 + SHA-256 校验 + 逐包重建摘要与切片 -> 原子替换缓存文件。
 * 任一环节失败时保留旧缓存；完全无缓存时抛出 [MarketException]。
 *
 * 差异说明：F-Droid 官方提供基于 JSON Patch 的 index diff，但对 60MB 文档做
 * 增量补丁需要整档 DOM 或同等的文档重写器，复杂度与收益不成比例，首期不做，
 * 每次索引变化（约每日 1 次）都全量重建；下载走 gzip，流量成本约 20MB。
 */
internal class JvmFdroidIndexCache(
    private val rootDir: File,
    private val client: HttpClient,
    config: FdroidApiConfig = FdroidApiConfig(),
    archive: Boolean = false,
    private val signingFingerprint: String? = null,
) : FdroidIndexCache {
    private val proxySource = ProxySource(config.source)
    private val indexBase = (if (archive) config.archiveBase else config.repoBase).trimEnd('/')
    // 只有官方主仓可从同一仓库的镜像补取索引。显式镜像、归档、第三方和自建仓库保持独立。
    private val indexBases = if (!archive && signingFingerprint == null && config == FdroidApiConfig()) {
        listOf(indexBase, TunaApiConfig.repoBase, FdroidNjuMirrorApiConfig.repoBase)
    } else listOf(indexBase)
    private val json = FdroidJson
    private val mutex = Mutex()
    private var cachedSummary: FdroidIndexSummary? = null
    private var lastEntryCheckMs = 0L

    override suspend fun summary(): FdroidIndexSummary = mutex.withLock { summaryLocked() }

    private suspend fun summaryLocked(): FdroidIndexSummary {
        val now = System.currentTimeMillis()
        val current = cachedSummary ?: loadSummaryFromDisk()?.also {
            cachedSummary = it
            lastEntryCheckMs = it.builtAtMs
        }
        if (current != null && now - lastEntryCheckMs in 0L until ENTRY_CHECK_INTERVAL_MS) return current
        return try {
            refreshLocked()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (current == null) throw e
            lastEntryCheckMs = now
            current
        }
    }

    suspend fun sync(): Int = mutex.withLock { refreshLocked().apps.size }

    override suspend fun fragment(packageName: String): FdroidAppFragment? = mutex.withLock {
        val file = fragmentFile(packageName) ?: return@withLock null
        // 摘要未收录的包不会有切片，尤其是手动检查其他商店的应用时，不能再次下载完整索引。
        if (packageName !in summaryLocked().apps) return@withLock null
        readFragment(file)?.let { return@withLock it }
        refreshLocked(forceRebuild = true)
        readFragment(file)
    }

    private suspend fun refreshLocked(forceRebuild: Boolean = false): FdroidIndexSummary {
        val meta = readMeta()
        val (base, entry) = tryIndexBases { base ->
            val candidate = fetchEntry(base)
            if (candidate.timestamp < (meta?.indexTimestamp ?: 0L)) {
                throw MarketException("F-Droid repository index is older than the verified cache")
            }
            base to candidate
        }
        val current = if (!forceRebuild && meta?.schemaVersion == CACHE_SCHEMA &&
            meta.indexSha256.equals(entry.index.sha256, ignoreCase = true)) {
            (cachedSummary ?: loadSummaryFromDisk())?.takeIf { it.indexSha256 == meta.indexSha256 }
        } else null
        val result = current ?: withContext(Dispatchers.IO) {
            rootDir.mkdirs()
            // 切换下载地址时沿用已取得的哈希，拒绝尚未同步到该版本的镜像。
            val summary = tryIndexBases(base) { downloadIndex(it, entry) }
            writeSummaryAndMeta(summary, entry)
            summary
        }
        cachedSummary = result
        lastEntryCheckMs = System.currentTimeMillis()
        return result
    }

    private suspend fun <T> tryIndexBases(first: String = indexBase, request: suspend (String) -> T): T {
        var index = indexBases.indexOf(first)
        while (true) {
            try {
                // 代理跟随请求来源。官方镜像与独立清华源共用缓存，自建仓库也可从设置页直接同步。
                val context = currentCoroutineContext()[ProxySource] ?: proxySource
                return withContext(context) { request(indexBases[index]) }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (index == indexBases.lastIndex ||
                    (e !is IOException && e !is MarketException && e !is SerializationException && e !is SecurityException)
                ) throw e
                index++
            }
        }
    }

    private suspend fun downloadIndex(base: String, entry: FdroidEntryJson): FdroidIndexSummary {
        val url = "$base/index-v2.json"
        if (signingFingerprint != null) {
            // 自建仓库保留下载大小限制，校验入口签名后才处理索引。
            val download = File(rootDir, INDEX_TMP_NAME)
            try {
                download.outputStream().use { output ->
                    client.readFdroidFile(url, output, 128 * 1024 * 1024L) {
                        header(HttpHeaders.UserAgent, FdroidApiUserAgent)
                        timeout { requestTimeoutMillis = INDEX_TIMEOUT_MS }
                    }
                }
                return download.inputStream().use { parseAndBuild(it, entry) }
            } finally {
                download.delete()
            }
        }
        return client.prepareGet(url) {
            header(HttpHeaders.UserAgent, FdroidApiUserAgent)
            header(HttpHeaders.AcceptEncoding, "gzip")
            // 由镜像切换提供重试，避免共享客户端在不可达的同一站点上耗尽检查时限。
            if (indexBases.size > 1) retry { noRetry() }
            timeout {
                requestTimeoutMillis = INDEX_TIMEOUT_MS
                if (indexBases.size > 1) {
                    connectTimeoutMillis = 5_000
                    socketTimeoutMillis = 10_000
                }
            }
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw MarketException("F-Droid 索引下载失败：HTTP ${response.status.value}")
            }
            // 在网络传输期间同步解压、校验和生成缓存，不在内存里积攒整个响应体。
            response.bodyAsChannel().toInputStream(currentCoroutineContext().job).use { parseAndBuild(it, entry) }
        }
    }

    /**
     * 流式解析下载文件并构建摘要 + 切片：gzip 魔数嗅探 -> SHA-256 校验 ->
     * 逐包解码写入 fragments.tmp -> 校验通过后原子替换 fragments 目录。
     * 校验哈希是 entry.json 给出的未压缩内容哈希。
     */
    private suspend fun parseAndBuild(input: InputStream, entry: FdroidEntryJson): FdroidIndexSummary {
        val context = currentCoroutineContext()
        val digest = MessageDigest.getInstance("SHA-256")
        val apps = HashMap<String, FdroidAppSummary>(entry.numPackages.coerceIn(0, 50_000) * 2)
        val tmpFragments = File(rootDir, FRAGMENTS_TMP_DIR)
        tmpFragments.deleteRecursively()
        tmpFragments.mkdirs()
        try {
            val pushback = PushbackInputStream(BufferedInputStream(input, STREAM_BUFFER_BYTES), 2)
            val stream = if (isGzip(pushback)) GZIPInputStream(pushback, STREAM_BUFFER_BYTES) else pushback
            FdroidIndexScanner(DigestInputStream(stream, digest)).use { scanner ->
                scanner.forEachPackage { packageName, packageJson ->
                    context.ensureActive()
                    if (!validPackageName(packageName)) throw MarketException("Invalid package name in F-Droid index")
                    val app = json.decodeFromString<FdroidIndexPackage>(packageJson)
                    apps[packageName] = app.toSummary(packageName)
                    File(tmpFragments, "$packageName.json")
                        .writeText(json.encodeToString(FdroidAppFragment.serializer(), app.toFragment(packageName)))
                }
            }
            context.ensureActive()
            val actual = digest.digest().toHexString()
            if (!actual.equals(entry.index.sha256, ignoreCase = true)) {
                throw MarketException("F-Droid 索引内容校验失败（sha256 不匹配）")
            }
        } catch (e: Exception) {
            tmpFragments.deleteRecursively()
            throw e
        }
        // 校验通过后才替换正式切片目录
        File(rootDir, FRAGMENTS_DIR).deleteRecursively()
        if (!tmpFragments.renameTo(File(rootDir, FRAGMENTS_DIR))) {
            // renameTo 可能因目标被占用而失败（Windows 常见）：回退为复制
            tmpFragments.copyRecursively(File(rootDir, FRAGMENTS_DIR))
            tmpFragments.deleteRecursively()
        }
        return FdroidIndexSummary(
            indexSha256 = entry.index.sha256.lowercase(),
            builtAtMs = System.currentTimeMillis(),
            indexTimestamp = entry.timestamp,
            apps = apps,
        )
    }

    /** 摘要与 meta 落盘；先写临时文件再替换，任意时点崩溃都不会破坏旧缓存。 */
    private fun writeSummaryAndMeta(summary: FdroidIndexSummary, entry: FdroidEntryJson) {
        val summaryJson = json.encodeToString(FdroidIndexSummary.serializer(), summary)
        replaceFile(File(rootDir, SUMMARY_TMP_NAME), File(rootDir, SUMMARY_NAME)) { it.writeText(summaryJson) }
        val meta = FdroidIndexMeta(
            indexSha256 = summary.indexSha256,
            indexTimestamp = entry.timestamp,
            numPackages = entry.numPackages,
            fetchedAtMs = System.currentTimeMillis(),
            schemaVersion = CACHE_SCHEMA,
        )
        val metaJson = json.encodeToString(FdroidIndexMeta.serializer(), meta)
        replaceFile(File(rootDir, META_TMP_NAME), File(rootDir, META_NAME)) { it.writeText(metaJson) }
    }

    private inline fun replaceFile(tmp: File, target: File, write: (File) -> Unit) {
        write(tmp)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private suspend fun fetchEntry(base: String): FdroidEntryJson {
        // 官方站元数据不可达时，镜像必须给出由官方仓库证书签名的入口。
        val fingerprint = if (base == indexBase) signingFingerprint else OFFICIAL_FINGERPRINT
        val text = if (fingerprint != null) {
            signedFdroidEntry(client, base, fingerprint, mirrorFallback = base != indexBase)
        } else {
            val response = client.get("$base/entry.json") {
                fdroidEntryRequest()
                if (indexBases.size > 1) retry { noRetry() }
            }
            if (!response.status.isSuccess()) throw MarketException("F-Droid repository request failed: HTTP ${response.status.value}")
            response.bodyAsText()
        }
        val root = parseFdroidObject(text)
        val index = root.fdjObject("index") ?: throw MarketException("F-Droid 仓库元数据格式异常")
        if (index.fdjString("name").removePrefix("/") != "index-v2.json" ||
            !index.fdjString("sha256").matches(INDEX_HASH)) {
            throw MarketException("Invalid F-Droid index metadata")
        }
        return FdroidEntryJson(
            timestamp = root.fdjLong("timestamp"),
            maxAge = root.fdjLong("maxAge").toInt(),
            index = FdroidIndexAsset(
                name = index.fdjString("name"),
                sha256 = index.fdjString("sha256"),
                size = index.fdjLong("size"),
            ),
            numPackages = index.fdjLong("numPackages").toInt(),
        )
    }

    private fun readMeta(): FdroidIndexMeta? {
        val file = File(rootDir, META_NAME)
        if (!file.isFile) return null
        return runCatching { json.decodeFromString<FdroidIndexMeta>(file.readText()) }.getOrNull()
    }

    private fun loadSummaryFromDisk(): FdroidIndexSummary? {
        val file = File(rootDir, SUMMARY_NAME)
        if (!file.isFile) return null
        return runCatching { json.decodeFromString<FdroidIndexSummary>(file.readText()) }.getOrNull()
    }

    private fun readFragment(file: File): FdroidAppFragment? {
        if (!file.isFile) return null
        return runCatching { json.decodeFromString<FdroidAppFragment>(file.readText()) }.getOrNull()
    }

    /** 包名仅允许字母/数字/点/下划线/连字符，杜绝路径穿越。 */
    private fun fragmentFile(packageName: String): File? {
        if (!validPackageName(packageName)) return null
        return File(File(rootDir, FRAGMENTS_DIR), "$packageName.json")
    }

    private fun validPackageName(packageName: String): Boolean = packageName.isNotEmpty() &&
        packageName.length <= MAX_PACKAGE_NAME_LENGTH && packageName.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }

    /** gzip 魔数嗅探：读取两字节判定后回退，兼容各引擎不同的压缩透传行为。 */
    private fun isGzip(stream: PushbackInputStream): Boolean {
        val head = ByteArray(2)
        var read = 0
        while (read < head.size) {
            val n = stream.read(head, read, head.size - read)
            if (n == -1) break
            read += n
        }
        val gzip = read == 2 && head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte()
        if (read > 0) stream.unread(head, 0, read)
        return gzip
    }

    private fun FdroidIndexPackage.toSummary(packageName: String): FdroidAppSummary {
        val versions = versions.values.mapNotNull { it.toSummaryVersion() }.sortedByDescending(FdroidSummaryVersion::versionCode)
        // F-Droid 客户端同款策略：优先推无 antiFeatures 的最高版本
        val latest = versions.firstOrNull { it.antiFeatures.isEmpty() } ?: versions.firstOrNull()
        return FdroidAppSummary(
            displayName = metadata.name.fdroidLocalized().ifBlank { packageName },
            summary = metadata.summary.fdroidLocalized(),
            icon = metadata.icon.fdroidAssetPath(),
            categories = metadata.categories,
            license = metadata.license,
            preferredSigner = metadata.preferredSigner.trim().lowercase(),
            lastUpdated = metadata.lastUpdated,
            latest = latest,
        )
    }

    private fun FdroidIndexVersion.toSummaryVersion(): FdroidSummaryVersion? {
        val manifest = manifest ?: return null
        val file = file ?: return null
        if (manifest.versionCode <= 0L || file.name.isBlank()) return null
        return FdroidSummaryVersion(
            versionName = manifest.versionName,
            versionCode = manifest.versionCode,
            apkName = file.name,
            apkSha256 = file.sha256,
            apkSize = file.size,
            added = added,
            minSdkVersion = manifest.usesSdk?.minSdkVersion ?: 0,
            signers = manifest.signer?.sha256.orEmpty().map(String::trim),
            antiFeatures = antiFeatures.keys.toList(),
            whatsNew = whatsNew.fdroidLocalized(),
        )
    }

    private fun FdroidIndexPackage.toFragment(packageName: String): FdroidAppFragment = FdroidAppFragment(
        packageName = packageName,
        name = metadata.name,
        summary = metadata.summary,
        description = metadata.description,
        icon = metadata.icon,
        screenshots = metadata.screenshots,
        categories = metadata.categories,
        license = metadata.license,
        authorName = metadata.authorName,
        authorEmail = metadata.authorEmail,
        sourceCode = metadata.sourceCode,
        webSite = metadata.webSite,
        changelog = metadata.changelog,
        preferredSigner = metadata.preferredSigner.trim().lowercase(),
        added = metadata.added,
        lastUpdated = metadata.lastUpdated,
        versions = versions.values.mapNotNull { it.toFragmentVersion() }.sortedByDescending(FdroidFragmentVersion::versionCode),
    )

    private fun FdroidIndexVersion.toFragmentVersion(): FdroidFragmentVersion? {
        val manifest = manifest ?: return null
        val file = file ?: return null
        if (manifest.versionCode <= 0L || file.name.isBlank()) return null
        return FdroidFragmentVersion(
            versionName = manifest.versionName,
            versionCode = manifest.versionCode,
            added = added,
            apkName = file.name,
            apkSha256 = file.sha256,
            apkSize = file.size,
            minSdkVersion = manifest.usesSdk?.minSdkVersion ?: 0,
            targetSdkVersion = manifest.usesSdk?.targetSdkVersion ?: 0,
            signers = manifest.signer?.sha256.orEmpty().map(String::trim),
            whatsNew = whatsNew,
            antiFeatures = antiFeatures.keys.toList(),
            declaredPermissions = (manifest.usesPermission + manifest.usesPermissionSdk23)
                .map { it.name }.filter(String::isNotBlank).distinct().sorted(),
        )
    }

    private companion object {
        // 官方主仓证书指纹，见 https://f-droid.org/repo/
        const val OFFICIAL_FINGERPRINT = "43238d512c1e5eb2d6569f4a3afbf5523418b82e0a3ed1552770abb9a9c9ccab"
        val INDEX_HASH = Regex("[A-Fa-f0-9]{64}")
        const val CACHE_SCHEMA = 1
        const val META_NAME = "meta.json"
        const val SUMMARY_NAME = "summary.json"
        const val META_TMP_NAME = "meta.json.tmp"
        const val SUMMARY_TMP_NAME = "summary.json.tmp"
        const val INDEX_TMP_NAME = "index-v2.json.tmp"
        const val FRAGMENTS_DIR = "fragments"
        const val FRAGMENTS_TMP_DIR = "fragments.tmp"
        const val MAX_PACKAGE_NAME_LENGTH = 255

        /** 索引体积大且弱网常见：独立于共享客户端 60s 的专属超时。 */
        const val INDEX_TIMEOUT_MS = 15 * 60 * 1000L

        /** 进程内 entry.json 新鲜度复查间隔。 */
        const val ENTRY_CHECK_INTERVAL_MS = 30 * 60 * 1000L

        const val STREAM_BUFFER_BYTES = 64 * 1024
    }
}
