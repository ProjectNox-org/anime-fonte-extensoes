package eu.kanade.tachiyomi.animeextension.pt.streambetter

import eu.kanade.tachiyomi.animesource.model.SAnime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.jsoup.Jsoup
import java.text.SimpleDateFormat
import java.util.Locale

internal enum class StreamBetterKind(
    val title: String,
    val prefKey: String,
    val endpoint: String,
) {
    ANIME("Animes", "pref_anime", "animes"),
    SERIES("Séries", "pref_series", "series"),
    MOVIE("Filmes", "pref_movie", "filmes"),
    DORAMA("Doramas", "pref_dorama", "doramas"),
}

internal data class StreamBetterItem(
    val tmdbId: Int,
    val title: String,
    val thumbnail: String,
    val kind: StreamBetterKind,
)

internal data class StreamBetterPage(
    val items: List<StreamBetterItem>,
    val hasNextPage: Boolean,
)

internal data class StreamBetterIds(
    val anime: Set<Int>,
    val dorama: Set<Int>,
    val movie: Set<Int>,
    val tv: Set<Int>,
)

internal data class StreamBetterDetail(
    val tmdbId: Int?,
    val title: String,
    val thumbnail: String,
    val description: String,
    val genres: String,
    val author: String?,
    val status: Int,
    val isMovie: Boolean,
    val watchUrl: String?,
    val seasons: List<Int>,
)

internal data class StreamBetterEpisode(
    val name: String,
    val episodeNumber: Float,
    val dateUpload: Long,
    val url: String,
    val season: Int,
    val episode: Int?,
)

internal object StreamBetterFilters {
    fun selectedKinds(
        anime: Boolean,
        series: Boolean,
        movie: Boolean,
        dorama: Boolean,
    ): Set<StreamBetterKind> = buildSet {
        if (anime) add(StreamBetterKind.ANIME)
        if (series) add(StreamBetterKind.SERIES)
        if (movie) add(StreamBetterKind.MOVIE)
        if (dorama) add(StreamBetterKind.DORAMA)
    }
}

internal object StreamBetterParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private const val SITE_BASE = "https://streambetter.me"
    private const val TMDB_W500 = "https://image.tmdb.org/t/p/w500"
    private const val FALLBACK_COVER = "$SITE_BASE/apple-touch-icon.png"

    fun parseCatalog(body: String, kind: StreamBetterKind, page: Int): StreamBetterPage {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return StreamBetterPage(emptyList(), false)
        val titles = root["titles"] as? JsonArray ?: JsonArray(emptyList())
        val items = titles.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val contentKind = obj.str("content_kind")
            if (kind == StreamBetterKind.SERIES && (contentKind.equals("anime", true) || contentKind.equals("dorama", true))) {
                return@mapNotNull null
            }
            val tmdbId = obj.intValue("tmdb_id") ?: obj.intValue("id") ?: return@mapNotNull null
            val title = obj.str("title").trim()
            if (tmdbId <= 0 || title.isBlank()) return@mapNotNull null
            StreamBetterItem(
                tmdbId = tmdbId,
                title = title,
                thumbnail = coverUrl(obj.str("poster_path")),
                kind = kind,
            )
        }.distinctBy { it.tmdbId }
        val pagination = root["pagination"] as? JsonObject
        val current = pagination?.intValue("currentPage") ?: page
        val totalPages = pagination?.intValue("totalPages") ?: 0
        val totalItems = pagination?.intValue("totalItems") ?: 0
        val limit = pagination?.intValue("limit") ?: items.size.coerceAtLeast(1)
        val hasNext = if (totalPages > 0) current < totalPages else totalItems > page * limit
        return StreamBetterPage(items, hasNext)
    }

    fun parseRecents(body: String, selectedKinds: Set<StreamBetterKind>, ids: StreamBetterIds): StreamBetterPage {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return StreamBetterPage(emptyList(), false)
        val titles = root["titles"] as? JsonArray ?: JsonArray(emptyList())
        val items = titles.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val tmdbId = obj.intValue("tmdb_id") ?: return@mapNotNull null
            val title = obj.str("title").trim()
            if (tmdbId <= 0 || title.isBlank()) return@mapNotNull null
            val kind = classify(tmdbId, obj.str("type"), ids) ?: return@mapNotNull null
            if (kind !in selectedKinds) return@mapNotNull null
            StreamBetterItem(
                tmdbId = tmdbId,
                title = title,
                thumbnail = coverUrl(obj.str("poster_path")),
                kind = kind,
            )
        }.distinctBy { it.tmdbId }
        val pagination = root["pagination"] as? JsonObject
        val current = pagination?.intValue("currentPage") ?: 1
        val totalPages = pagination?.intValue("totalPages") ?: 0
        val totalItems = pagination?.intValue("totalItems") ?: 0
        return StreamBetterPage(items, totalPages > current || (totalPages == 0 && totalItems > 0 && items.isNotEmpty()))
    }

    fun parseIds(body: String): StreamBetterIds {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return StreamBetterIds(emptySet(), emptySet(), emptySet(), emptySet())
        val ids = root["ids"] as? JsonObject
        fun values(key: String): Set<Int> = (ids?.get(key) as? JsonArray).orEmpty().mapNotNull { element ->
            val primitive = element as? JsonPrimitive ?: return@mapNotNull null
            primitive.intOrNull ?: primitive.contentOrNull?.toIntOrNull()
        }.toSet()
        return StreamBetterIds(
            anime = values("anime"),
            dorama = values("dorama"),
            movie = values("movie"),
            tv = values("tv"),
        )
    }

    fun parseSearch(body: String, selectedKinds: Set<StreamBetterKind>, ids: StreamBetterIds): List<StreamBetterItem> {
        val array = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val tmdbId = obj.intValue("id") ?: return@mapNotNull null
            val title = obj.str("title").trim()
            if (tmdbId <= 0 || title.isBlank()) return@mapNotNull null
            val kind = classify(tmdbId, obj.str("media_type"), ids) ?: return@mapNotNull null
            if (kind !in selectedKinds) return@mapNotNull null
            StreamBetterItem(
                tmdbId = tmdbId,
                title = title,
                thumbnail = coverUrl(obj.str("poster_path")),
                kind = kind,
            )
        }.distinctBy { it.tmdbId }
    }

    fun parseDetail(html: String, canonicalPath: String): StreamBetterDetail {
        val doc = Jsoup.parse(html)
        val metaTitle = doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty()
        val title = doc.selectFirst(".titulo-info h1, h1")?.text()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: metaTitle.substringBefore(" (").substringBefore(" —").trim()
        val ogImage = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty()
        val poster = doc.selectFirst(".titulo-poster img[src], .titulo-hero img.titulo-poster[src], img.titulo-poster[src]")
            ?.attr("abs:src").orEmpty()
        val thumbnail = coverUrl(ogImage.ifBlank { poster })
        val badge = doc.selectFirst(".badge")?.text().orEmpty()
        val watchElement = doc.selectFirst(".watch-btn[data-watch], button[data-watch], a[data-watch]")
        val watchUrl = watchElement?.attr("data-watch")?.trim()?.takeIf { it.startsWith("/") }
        val seasons = doc.select("details.season-block[data-season]")
            .mapNotNull { it.attr("data-season").toIntOrNull() }
            .distinct()
            .sorted()
        val isMovie = badge.contains("Filme", true) || watchUrl?.startsWith("/filme/") == true
        val genres = doc.select(".genre-chips .genre-chip, .genre-chips-group .genre-chip")
            .map { it.text().trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(", ")
        val chips = doc.select(".info-chips .info-chip").map { it.text().trim() }
        val statusText = chips.firstOrNull { it.startsWith("Status:", true) }.orEmpty().substringAfter(":", "").trim()
        val status = when {
            statusText.contains("Encerrada", true) || statusText.contains("Finalizada", true) ||
                statusText.contains("Lançado", true) || statusText.contains("Lançada", true) -> SAnime.COMPLETED
            statusText.contains("Em exibição", true) || statusText.contains("Em andamento", true) ||
                statusText.contains("Em produção", true) -> SAnime.ONGOING
            else -> SAnime.UNKNOWN
        }
        val synopsis = doc.selectFirst("p.titulo-overview, .titulo-overview")?.text()?.trim().orEmpty()
            .ifBlank { doc.selectFirst("meta[name=description]")?.attr("content").orEmpty().trim() }
        val extras = parseExtraDetails(doc)
        val author = extras["Criado por"]
            ?: extras["Produtoras"]
            ?: extras["Direção"]
            ?: extras["Estúdio"]
        val tmdbId = Regex("^/(?:filme|serie)/(\\d+)").find(watchUrl.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: Regex("/titulo/(\\d+)").find(canonicalPath)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return StreamBetterDetail(
            tmdbId = tmdbId,
            title = title,
            thumbnail = thumbnail,
            description = synopsis,
            genres = genres,
            author = author?.takeIf { it.isNotBlank() },
            status = status,
            isMovie = isMovie,
            watchUrl = watchUrl,
            seasons = seasons,
        )
    }

    fun parseSeasonEpisodes(html: String, season: Int): List<StreamBetterEpisode> {
        val doc = Jsoup.parse(html)
        val block = doc.selectFirst("details.season-block[data-season=$season]")
            ?: doc.selectFirst("details.season-block[open]")
            ?: return emptyList()
        return block.select("li.episode-row").mapNotNull { row ->
            val watchPath = row.selectFirst(".watch-btn[data-watch], [data-watch]")?.attr("data-watch")?.trim()
                ?.takeIf { it.startsWith("/serie/") }
                ?: Regex("/serie/\\d+/\\d+/\\d+")
                    .find(row.selectFirst(".embed-btn[data-embed]")?.attr("data-embed").orEmpty())
                    ?.value
                ?: return@mapNotNull null
            val match = Regex("^/serie/(\\d+)/(\\d+)/(\\d+)").find(watchPath) ?: return@mapNotNull null
            val epNumberText = row.selectFirst(".ep-number")?.text().orEmpty()
            val epNumber = Regex("(\\d+)").find(epNumberText)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: match.groupValues[3].toIntOrNull()
                ?: 0
            val epTitle = row.selectFirst(".ep-title")?.text()?.trim().orEmpty()
                .ifBlank { row.selectFirst(".episode-still img[alt]")?.attr("alt").orEmpty().trim() }
            val name = buildString {
                append("T").append(match.groupValues[2]).append(" E").append(epNumber)
                if (epTitle.isNotBlank()) append(" - ").append(epTitle)
            }
            val dateText = row.selectFirst(".ep-air-date")?.text().orEmpty()
            StreamBetterEpisode(
                name = name,
                episodeNumber = epNumber.toFloat(),
                dateUpload = parseDate(dateText),
                url = "/serie/${match.groupValues[1]}/${match.groupValues[2]}/${match.groupValues[3]}",
                season = match.groupValues[2].toIntOrNull() ?: season,
                episode = match.groupValues[3].toIntOrNull(),
            )
        }
    }

    fun sortDescending(episodes: List<StreamBetterEpisode>): List<StreamBetterEpisode> = episodes.sortedWith(
        compareByDescending<StreamBetterEpisode> { it.season }.thenByDescending { it.episode ?: 0 },
    )

    fun classify(tmdbId: Int, mediaType: String?, ids: StreamBetterIds): StreamBetterKind? = when {
        tmdbId in ids.anime -> StreamBetterKind.ANIME
        tmdbId in ids.dorama -> StreamBetterKind.DORAMA
        mediaType.equals("movie", true) && tmdbId in ids.movie -> StreamBetterKind.MOVIE
        mediaType.equals("tv", true) && tmdbId in ids.tv -> StreamBetterKind.SERIES
        tmdbId in ids.movie -> StreamBetterKind.MOVIE
        tmdbId in ids.tv -> StreamBetterKind.SERIES
        else -> null
    }

    private fun JsonObject.str(key: String): String {
        val value = this[key] as? JsonPrimitive ?: return ""
        return value.contentOrNull.orEmpty()
    }

    private fun JsonObject.intValue(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.intOrNull ?: primitive.contentOrNull?.toIntOrNull()
    }

    private fun coverUrl(raw: String): String {
        val value = raw.trim()
        return when {
            value.isBlank() -> FALLBACK_COVER
            value.startsWith("http://") || value.startsWith("https://") -> value
            else -> "$TMDB_W500/${value.trimStart('/')}"
        }
    }

    private fun parseExtraDetails(doc: org.jsoup.nodes.Document): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var label: String? = null
        for (element in doc.select(".extra-details-list > *")) {
            when {
                element.hasClass("extra-detail-label") -> label = element.text().trim()
                element.hasClass("extra-detail-value") -> {
                    val key = label
                    if (!key.isNullOrBlank()) result[key] = element.text().trim()
                    label = null
                }
            }
        }
        return result
    }

    private fun parseDate(text: String): Long {
        val match = Regex("(\\d{2})/(\\d{2})/(\\d{4})").find(text) ?: return 0L
        return runCatching {
            SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).apply { isLenient = false }
                .parse(match.value)?.time ?: 0L
        }.getOrDefault(0L)
    }
}
