package eu.kanade.tachiyomi.animeextension.pt.atlasanime

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import org.jsoup.Jsoup
import java.net.URI
import java.util.Locale

internal data class AtlasItem(
    val id: String,
    val title: String,
    val thumbnail: String,
)

internal data class AtlasHome(
    val popular: List<AtlasItem>,
    val latest: List<AtlasItem>,
)

internal data class AtlasSearchResult(
    val items: List<AtlasItem>,
    val hasNextPage: Boolean,
)

internal data class AtlasDetail(
    val publicPath: String,
    val internalId: String,
    val format: String,
    val title: String,
    val thumbnail: String,
    val genres: String,
    val description: String,
    val author: String?,
)

internal data class AtlasEpisode(
    val name: String,
    val episodeNumber: Float,
    val key: String,
    val internalId: String,
    val scanlator: String? = null,
)

internal data class AtlasSource(
    val title: String,
    val url: String,
)

internal object AtlasAnimeParser {
    const val SEARCH_PAGE_SIZE = 48
    private const val MAL_COVER_BASE = "https://cdn.myanimelist.net/images/anime/"
    private val ID_REGEX = Regex("""^\d+$""")
    private val ASSISTIR_SUFFIX_REGEX = Regex("""\s+(?:Online|Grátis)(?:\s.*)?$""", RegexOption.IGNORE_CASE)
    private val AVC_CODEC_REGEX = Regex("""CODECS="[^"]*avc1""", RegexOption.IGNORE_CASE)
    private val BANDWIDTH_REGEX = Regex("""BANDWIDTH=(\d+)""")
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parseHome(body: String): AtlasHome {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return AtlasHome(emptyList(), emptyList())
        val sections = (root["sections"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
        fun findSection(key: String) = sections.firstOrNull { it.str("key") == key }

        val popularSection = listOf("most-liked", "top-10", "top-airing").firstNotNullOfOrNull { findSection(it) }
        return AtlasHome(
            popular = parseItems(popularSection, preferPoster = true),
            latest = parseItems(findSection("new-episodes"), preferPoster = true),
        )
    }

    fun parseSearch(body: String, page: Int): AtlasSearchResult {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return AtlasSearchResult(emptyList(), false)
        val total = root["total"].intOrNull() ?: 0
        val seen = HashSet<String>()
        val items = (root["items"] as? JsonArray).orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            if (id.startsWith("cineflix-") || !ID_REGEX.matches(id)) return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            val title = cleanTitle(obj.str("title") ?: return@mapNotNull null)
            val thumbnail = malCover(obj.str("art")) ?: obj.str("poster")?.takeIf(::isHttpUrl).orEmpty()
            AtlasItem(id, title, thumbnail)
        }
        val hasNextPage = total > 0 && page * SEARCH_PAGE_SIZE < total
        return AtlasSearchResult(items, hasNextPage)
    }

    fun parseDetail(html: String, publicPath: String): AtlasDetail {
        val doc = Jsoup.parse(html)
        val entry = doc.selectFirst("script#public-title-entry")?.data()
            ?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }

        val internalId = entry.str("id") ?: publicPath.trim('/').substringAfterLast('/')
        val title = cleanTitle(entry.str("title") ?: doc.selectFirst("h1")?.text() ?: doc.title())
        val thumbnail = entry.str("poster")?.takeIf(::isHttpUrl)
            ?: malCover(entry.str("art"))
            ?: doc.selectFirst("img.detail-art")?.let { it.absUrl("src").ifBlank { it.attr("src") } }?.takeIf(::isHttpUrl)
            ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf(::isHttpUrl)
            ?: ""

        val entryGenres = (entry?.get("genres") as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }
            .joinToString(", ")
        val genres = entryGenres.ifBlank { doc.selectFirst("p#meta")?.text().orEmpty() }

        val summary = doc.selectFirst("#atlas-resumo")?.text()?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("#synopsis")?.text()?.takeIf { it.isNotBlank() }
            ?: entry.str("about")
            ?: entry.str("synopsis")
            ?: entry.str("description")
            ?: doc.selectFirst("meta[name=description]")?.attr("content")?.takeIf { it.isNotBlank() }
            ?: ""

        val ficha = doc.selectFirst("section#atlas-ficha")
        val fichaLine = ficha?.selectFirst("p")?.text()?.takeIf { it.isNotBlank() }
            ?: ficha?.text().orEmpty()
                .substringAfter("Ficha técnica", "")
                .substringBefore("Obras relacionadas")
                .substringBefore("Animes com temas em comum")
                .substringBefore("Dados de Anime")
                .trim()
                .takeIf { it.isNotBlank() }
                .orEmpty()
        val fichaParts = fichaLine.split("·").map { it.trim() }.filter { it.isNotBlank() }
        val year = entry?.get("year").intOrNull()
        val format = entry.str("format")
            ?.takeIf { it.isNotBlank() }
            ?: fichaParts.firstOrNull().orEmpty().takeIf { it.isNotBlank() }
            ?: "Série de TV"
        val studio = fichaParts.takeIf { it.size >= 2 }?.lastOrNull()?.takeIf { it != format }
        val isMovie = format.contains("Filme", ignoreCase = true)

        val info = buildList {
            year?.takeIf { it > 0 }?.let { add("Ano: $it") }
            add("Formato: $format")
            studio?.let { add("Estúdio: $it") }
            if (!isMovie) add("Status: Não informado pelo site")
        }.joinToString("\n")
        val description = listOf(summary.trim(), info)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")

        return AtlasDetail(
            publicPath = publicPath,
            internalId = internalId,
            format = format,
            title = title,
            thumbnail = thumbnail,
            genres = genres,
            description = description,
            author = studio,
        )
    }

    fun parseEpisodes(body: String?, internalId: String, isMovie: Boolean = false): List<AtlasEpisode> {
        val root = body?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
        val episodes = root?.get("episodes") as? JsonObject
        if (episodes == null || episodes.isEmpty()) {
            return if (isMovie) {
                listOf(AtlasEpisode(name = "Filme", episodeNumber = 1f, key = "filme", internalId = internalId))
            } else {
                emptyList()
            }
        }
        val numeric = episodes.entries.filter { it.key.toDoubleOrNull() != null }
            .sortedByDescending { it.key.toDouble() }
        val other = episodes.entries.filter { it.key.toDoubleOrNull() == null }
            .sortedBy { it.key }
        return (numeric + other).map { (key, value) ->
            val audio = (value as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            AtlasEpisode(
                name = if (key.equals("filme", ignoreCase = true)) "Filme" else "Episódio $key",
                episodeNumber = key.toFloatOrNull() ?: 1f,
                key = key,
                internalId = internalId,
                scanlator = audio,
            )
        }
    }

    fun parseSources(body: String, apiBase: String): List<AtlasSource> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return emptyList()
        val sources = root["sources"] as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        return sources.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            if (obj.str("kind") != "hls") return@mapNotNull null
            val src = obj.str("src") ?: return@mapNotNull null
            val url = if (isHttpUrl(src)) src else "$apiBase$src"
            if (!seen.add(url)) return@mapNotNull null
            val edition = obj.str("edition").orEmpty()
            val editionLabel = when (edition.lowercase(Locale.ROOT)) {
                "dub-br" -> "Dublado"
                "sub-br" -> "Legendado"
                "sub-pt" -> "Legendado (PT)"
                "original" -> "Original"
                else -> edition
            }
            val label = obj.str("label") ?: "AnimeFire"
            val machineTranslated = (obj["machineTranslated"] as? JsonPrimitive)?.booleanOrNull == true
            val title = buildString {
                append(label)
                if (editionLabel.isNotBlank()) append(" - ").append(editionLabel)
                if (machineTranslated) append(" (Tradução automática)")
            }
            AtlasSource(title = title, url = url)
        }
    }

    fun selectAvcVariant(masterPlaylist: String, playlistUrl: String): String? {
        val lines = masterPlaylist.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        var bestUrl: String? = null
        var bestBandwidth = -1L
        for (i in lines.indices) {
            val line = lines[i]
            if (!line.startsWith("#EXT-X-STREAM-INF") || !AVC_CODEC_REGEX.containsMatchIn(line)) continue
            val variant = lines.drop(i + 1).firstOrNull { !it.startsWith("#") } ?: continue
            val bandwidth = BANDWIDTH_REGEX.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            if (bandwidth > bestBandwidth) {
                bestBandwidth = bandwidth
                bestUrl = runCatching { URI(playlistUrl).resolve(variant).toString() }.getOrNull()
            }
        }
        return bestUrl
    }

    private fun parseItems(section: JsonObject?, preferPoster: Boolean): List<AtlasItem> {
        val items = section?.get("items") as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        return items.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            val title = cleanTitle(obj.str("title") ?: return@mapNotNull null)
            val poster = obj.str("poster")?.takeIf(::isHttpUrl)
            val cover = malCover(obj.str("art"))
            val thumbnail = if (preferPoster) poster ?: cover else cover ?: poster
            AtlasItem(id, title, thumbnail.orEmpty())
        }
    }

    private fun cleanTitle(raw: String): String {
        var title = raw.trim()
        if (!title.startsWith("Assistir ", ignoreCase = true)) return title
        title = title.substring("Assistir ".length)
        title = ASSISTIR_SUFFIX_REGEX.replace(title, "")
        return title.trim()
    }

    private fun malCover(art: String?): String? {
        val value = art?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (isHttpUrl(value)) return value
        return "$MAL_COVER_BASE${value.trimStart('/')}l.jpg"
    }

    private fun isHttpUrl(value: String): Boolean = value.startsWith("http://") || value.startsWith("https://")

    private fun JsonObject?.str(key: String): String? {
        val element = this?.get(key) ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    }

    private fun Any?.intOrNull(): Int? {
        val element = this ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.content?.toIntOrNull()
    }
}
