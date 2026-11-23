package com.app.market.data.remote.google

import com.app.market.domain.exception.MarketException
import com.app.market.domain.model.market.AppCategory
import com.app.market.domain.model.market.CategoryOption
import com.app.market.domain.model.market.SearchPage
import com.aurora.gplayapi.api.TopChartType
import com.aurora.gplayapi.model.App
import com.aurora.gplayapi.model.BundleCursor
import com.aurora.gplayapi.model.ContentType
import com.aurora.gplayapi.web.PlayFormFactor
import com.aurora.gplayapi.web.WebPlayClient
import io.ktor.client.HttpClient
import java.util.Locale
import kotlinx.coroutines.CancellationException

internal class GooglePlayBrowsing(client: HttpClient) {
    private val engine = GooglePlayBrowsingEngine(client)
    private val play = WebPlayClient(engine, Locale.US, PlayFormFactor.PHONE)

    fun close() = engine.close()

    suspend fun options(category: AppCategory): List<CategoryOption> {
        val categories = browsingRequest("categories") {
            play.categories.all(category.playType).mapNotNull { entry ->
                val id = entry.browseUrl.categoryCode()?.takeIf { it.belongsTo(category) }
                val name = entry.title.trim()
                if (id == null || name.isEmpty()) null else CategoryOption(id, name)
            }.distinctBy { it.id }
        }
        return listOf(category.overview) + Chart.entries.map { it.option } + categories
    }

    suspend fun browse(category: AppCategory, optionId: String?, page: Int): SearchPage {
        if (page < 0) return emptyPage
        val id = optionId ?: category.overview.id
        val chart = Chart.entries.firstOrNull { it.option.id == id }
        if (chart != null) {
            if (page > 0) return emptyPage
            return browsingRequest("chart") {
                val apps = play.charts.cluster(category.playType.value, chart.type).apps
                apps.toSearchPage(hasMore = false).requireListings()
            }
        }

        if (id != category.overview.id && !id.belongsTo(category)) {
            throw MarketException("Invalid Google Play category")
        }
        return browsingRequest("category") {
            var bundle = if (id == category.overview.id) {
                play.streams.categoryStream(category.playType)
            } else {
                play.categories.stream("/store/apps/category/$id")
            }
            val cursors = mutableSetOf<BundleCursor>()
            repeat(page) {
                val next = bundle.next ?: return@browsingRequest emptyPage
                if (!cursors.add(next)) return@browsingRequest emptyPage
                bundle = play.streams.next(next)
            }
            bundle.clusters.flatMap { it.apps }.toSearchPage(
                hasMore = bundle.next?.let { it !in cursors } == true,
            ).let { result -> if (page == 0) result.requireListings() else result }
        }
    }
}

private enum class Chart(id: String, label: String, val type: TopChartType) {
    FREE("chart:free", "Top free", TopChartType.TOP_SELLING_FREE),
    PAID("chart:paid", "Top paid", TopChartType.TOP_SELLING_PAID),
    GROSSING("chart:grossing", "Top grossing", TopChartType.TOP_GROSSING);

    val option = CategoryOption(id, label)
}

private val AppCategory.playType: ContentType
    get() = when (this) {
        AppCategory.APPS -> ContentType.APPLICATION
        AppCategory.GAMES -> ContentType.GAME
    }

private val AppCategory.overview: CategoryOption
    get() = when (this) {
        AppCategory.APPS -> CategoryOption("overview", "All apps")
        AppCategory.GAMES -> CategoryOption("overview", "All games")
    }

private val categoryCodeFormat = Regex("[A-Z][A-Z0-9_]*")
private val emptyPage = SearchPage(emptyList(), false)

private fun String.categoryCode(): String? {
    val query = substringAfter('?', "").substringBefore('#').split('&')
    val code = query.firstOrNull { it.startsWith("scat=") }?.substringAfter('=')
        ?: query.firstOrNull { it.startsWith("cat=") }?.substringAfter('=')
        ?: substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
    return code.takeIf(categoryCodeFormat::matches)
}

private fun String.belongsTo(category: AppCategory): Boolean =
    categoryCodeFormat.matches(this) && when (category) {
        AppCategory.APPS -> this != "GAME" && !startsWith("GAME_")
        AppCategory.GAMES -> this == "GAME" || startsWith("GAME_")
    }

private fun List<App>.toSearchPage(hasMore: Boolean): SearchPage {
    val apps = asSequence()
        .filter { GOOGLE_PLAY_PACKAGE.matches(it.packageName) && it.displayName.isNotBlank() }
        .distinctBy { it.packageName }
        .map {
            googlePlayListing(
                packageName = it.packageName,
                title = it.displayName,
                icon = it.iconArtwork.url.takeIf { url -> url.startsWith("https://") }.orEmpty(),
                publisher = it.developerName,
                rating = it.rating.average.toDouble(),
            )
        }.toList()
    return SearchPage(apps, hasMore && apps.isNotEmpty())
}

private fun SearchPage.requireListings(): SearchPage {
    if (items.isEmpty()) throw MarketException("Google Play browsing response has no recognised listings")
    return this
}

private suspend fun <T> browsingRequest(operation: String, action: suspend () -> T): T = try {
    action()
} catch (exception: CancellationException) {
    throw exception
} catch (exception: MarketException) {
    throw exception
} catch (exception: Exception) {
    throw MarketException("Google Play $operation request failed", exception)
}
