package com.app.market.data.remote.fdroid

import com.app.market.data.local.PreferencesDataSource
import com.app.market.data.local.StringPreferenceKey
import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.download.DownloadMeta
import com.app.market.domain.model.market.HistoricalVersion
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.market.SearchPage
import com.app.market.domain.model.update.ManualUpdateRequest
import com.app.market.domain.model.update.ManualUpdateResult
import com.app.market.domain.model.update.ManualUpdateStatus
import com.app.market.domain.repository.CustomFdroidRepositories
import com.app.market.domain.repository.CustomFdroidRepository
import com.app.market.domain.repository.InstalledPackagesRepository
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal interface CustomFdroidApiFactory {
    fun create(repository: CustomFdroidRepository): CustomFdroidApi
}

internal class CustomFdroidApi(val api: FdroidApi, val sync: suspend () -> Int)

internal class CustomFdroidSource(
    private val preferences: PreferencesDataSource,
    private val factory: CustomFdroidApiFactory,
    private val installedPackages: InstalledPackagesRepository,
) : CustomFdroidRepositories {
    private val lock = Mutex()
    private val clients = mutableMapOf<String, CustomFdroidApi>()
    override val repositories: Flow<List<CustomFdroidRepository>> = preferences.observe(Repositories).map(::decode)

    override suspend fun add(url: String, fingerprint: String) = lock.withLock {
        val parsed = parseCustomRepository(url, fingerprint)
        val existing = configured()
        require(existing.size < 20 && existing.none { it.url == parsed.url })
        val client = factory.create(parsed)
        client.sync()
        save(existing + parsed)
        clients[parsed.url] = client
    }

    override suspend fun setEnabled(url: String, enabled: Boolean) = lock.withLock {
        save(configured().map { if (it.url == url) it.copy(enabled = enabled) else it })
    }

    override suspend fun remove(url: String) = lock.withLock {
        save(configured().filterNot { it.url == url })
        clients.remove(url)
        Unit
    }

    override suspend fun sync(url: String): Int {
        val repository = configured().singleOrNull { it.url == url } ?: throw missingRepository()
        return client(repository).sync()
    }

    suspend fun search(keyword: String, page: Int): SearchPage {
        val results = across { it.search(keyword, page) }
        return SearchPage(results.flatMap { it.items }, results.any { it.hasMore })
    }

    suspend fun detail(id: Long, packageName: String) = apiFor(id).appDetail(packageName)

    suspend fun download(app: MarketAppInfo): DownloadMeta {
        val meta = apiFor(app.appId).downloadMeta(app)
        if (app.versionCode > 0L && meta.versionCode != app.versionCode) throw MarketException("Selected F-Droid version is no longer listed")
        return meta
    }

    suspend fun history(id: Long, packageName: String, offset: Int) = apiFor(id).historicalVersions(packageName, offset)
    suspend fun historicalDownload(version: HistoricalVersion) = apiFor(version.appId).historicalDownloadMeta(version)

    suspend fun updates(): List<MarketAppInfo> {
        if (configured().none { it.enabled }) return emptyList()
        val installed = installedPackages.installed().filter { it.versionCode > 0 }
        if (installed.isEmpty()) return emptyList()
        return across { it.checkUpdates(installed) }.flatten().groupBy { it.packageName }.values.map { entries ->
            entries.maxBy { it.versionCode }
        }
    }

    suspend fun manualUpdate(request: ManualUpdateRequest): ManualUpdateResult {
        val installed = installedPackages.installedPackage(request.packageName)
        val signers = listOfNotNull(installed?.signerSha256) + installed?.signerSha256List.orEmpty()
        val results = across { it.checkManualUpdate(request, signers) }
        return results.maxByOrNull { it.app?.versionCode ?: if (it.status == ManualUpdateStatus.NOT_FOUND) -1L else 0L }
            ?: ManualUpdateResult(ManualUpdateStatus.NOT_FOUND)
    }

    private suspend fun <T> across(block: suspend (FdroidApi) -> T): List<T> {
        val results = mutableListOf<T>()
        var failure: Exception? = null
        for (repo in configured().filter { it.enabled }) {
            try {
                results += block(client(repo).api)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
            }
        }
        if (results.isEmpty()) failure?.let { throw it }
        return results
    }

    private suspend fun apiFor(id: Long): FdroidApi {
        val repository = configured().singleOrNull { it.enabled && customFdroidRepositoryId(it) == id }
            ?: throw missingRepository()
        return client(repository).api
    }

    private suspend fun client(repository: CustomFdroidRepository): CustomFdroidApi = lock.withLock {
        clients.getOrPut(repository.url) { factory.create(repository) }
    }

    private suspend fun configured() = decode(preferences.read(Repositories))

    private suspend fun save(items: List<CustomFdroidRepository>) {
        preferences.put(Repositories, Json.encodeToString(items.map { StoredRepository(it.url, it.fingerprint, it.enabled) }))
    }

    private fun decode(raw: String?): List<CustomFdroidRepository> = raw?.let {
        Json.decodeFromString<List<StoredRepository>>(it).map { row -> CustomFdroidRepository(row.url, row.fingerprint, row.enabled) }
    }.orEmpty()

    private fun missingRepository() = MarketException("The F-Droid repository is missing or disabled")

    @Serializable
    private data class StoredRepository(val url: String, val fingerprint: String, val enabled: Boolean)

    private companion object {
        val Repositories = StringPreferenceKey("fdroid_repositories", "repositories")
    }
}

internal fun parseCustomRepository(input: String, fingerprint: String): CustomFdroidRepository {
    val inputUrl = input.trim()
    require(inputUrl.startsWith("https://", ignoreCase = true))
    val url = Url(inputUrl)
    require(url.protocol == URLProtocol.HTTPS && url.host.isNotBlank() && url.user == null &&
        '@' !in inputUrl.substringAfter("://").substringBefore('/').substringBefore('?') && url.fragment.isEmpty())
    require(url.parameters.names().all { it.equals("fingerprint", ignoreCase = true) })
    val pin = fingerprint.ifBlank { url.parameters["fingerprint"].orEmpty() }.filterNot { it == ':' || it.isWhitespace() }.lowercase()
    require(pin.length == 64 && pin.all { it in '0'..'9' || it in 'a'..'f' })
    val base = url.toString().substringBefore('?').trimEnd('/')
    return CustomFdroidRepository(base, pin)
}

internal fun customFdroidRepositoryId(repository: CustomFdroidRepository): Long =
    fdroidStableId(repository.url + '#' + repository.fingerprint)
