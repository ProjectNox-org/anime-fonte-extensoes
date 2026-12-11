package eu.kanade.tachiyomi.animeextension.pt.anibunker

import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.select.Elements

private const val CARD = "a:has(> div.perfil--content)"
private val EPISODE_SUFFIX = Regex("-episodio-[^/]+-(legendado|dublado)$")
private val PLAYERJS_FILE = Regex("""file\s*:\s*"(\[[^"]+)"""")
private val PLAYERJS_ENTRY = Regex("""\[([^\]]+)](https?://[^,"]+)""")

class Entry(val path: String, val title: String, val cover: String)

data class Track(val value: String, val slug: String)

class EpisodeConfig(val id: String, val pageSize: Int, val order: String, val tracks: List<Track>)

data class Episode(val number: String, val title: String, val tracks: List<String>) {
    val label get() = when {
        tracks.size > 1 -> "Dub e Sub"
        else -> tracks.single().replaceFirstChar(Char::uppercase)
    }

    // Must not depend on the audios found: the app treats a new url as a new episode.
    fun url(animePath: String) = episodePath(animePath, number, if ("legendado" in tracks) "legendado" else "dublado")
}

data class Player(val id: String, val videoId: String, val name: String)

sealed class Link {
    data class Direct(val url: String) : Link()
    data class Blogger(val url: String) : Link()
    data class Mega(val url: String) : Link()
    data class Drive(val id: String) : Link()
    data class Embed(val url: String) : Link()
}

fun Document.catalogEntries(): List<Entry> = select(CARD).toEntries()

fun Document.latestDubs(): List<Entry> = select("section:has(.section--header:contains(dublagens)) $CARD").toEntries()

private fun Elements.toEntries(): List<Entry> = map {
    Entry(
        path = it.attr("href").replace(EPISODE_SUFFIX, ""),
        title = it.selectFirst("h3")!!.text(),
        cover = it.selectFirst("img")?.absUrl("src").orEmpty(),
    )
}.distinctBy { it.path }

fun Document.hasNextCatalogPage(): Boolean {
    fun pageOf(selector: String) = selectFirst(selector)?.attr("href")?.substringAfter("page=")?.substringBefore('&')?.toIntOrNull()
    val current = pageOf("ul.pagination li.active a") ?: return false
    val last = pageOf("ul.pagination li:last-child a") ?: return false
    return current < last
}

fun Document.info(label: String): String? = select("div.field-info")
    .firstOrNull { it.selectFirst("strong")?.text()?.removeSuffix(":") == label }
    ?.let { field -> field.text().substringAfter(':').trim() }

fun Document.episodeConfig(): EpisodeConfig? {
    val id = selectFirst("#idContent")?.attr("value") ?: return null
    return EpisodeConfig(
        id = id,
        pageSize = selectFirst("#vpp")?.attr("value")?.toIntOrNull() ?: 30,
        order = selectFirst("#order")?.attr("value") ?: "1",
        tracks = select("#eps--select option").map { Track(it.attr("value"), it.text()) },
    )
}

fun episodePath(animePath: String, number: String, track: String) = "$animePath-episodio-$number-$track"

/** One entry per episode number, newest first. */
fun mergeTracks(byTrack: List<Pair<String, List<EpisodeDto>>>): List<Episode> = byTrack
    .flatMap { (track, episodes) -> episodes.map { track to it } }
    .groupBy { it.second.number.content }
    .map { (number, found) ->
        val title = found.firstNotNullOfOrNull { it.second.title?.contentOrNull?.ifEmpty { null } }
        Episode(number, title.orEmpty(), found.map { it.first }.distinct())
    }
    .sortedByDescending { it.number.toFloatOrNull() ?: -1F }

/** (audio, page path) of both audios of an episode, preferred first. The other one may not exist. */
fun episodePages(url: String, preferred: String): List<Pair<String, String>> {
    val base = url.substringBeforeLast('-')
    return listOf("legendado", "dublado")
        .map { it to "$base-$it" }
        .sortedByDescending { it.first == preferred }
}

suspend fun allEpisodes(pageSize: Int, fetch: suspend (Int) -> List<EpisodeDto>): List<EpisodeDto> {
    val episodes = linkedMapOf<String, EpisodeDto>()
    var page = 1
    do {
        val batch = fetch(page++)
        val before = episodes.size
        batch.forEach { episodes[it.number.content] = it }
        // A repeated page adds nothing: stop instead of asking forever.
    } while (batch.size == pageSize && episodes.size > before)
    return episodes.values.toList()
}

fun Document.players(): List<Player> {
    val videoId = selectFirst("#videoContainer")?.attr("data-video-id").orEmpty()
    if (videoId.isEmpty()) return emptyList()
    // url_hd_3 is an Abyss player, which no extractor here can open.
    return select("button.player--button[data-player-id]:not([data-player-id=url_hd_3])")
        .map { Player(it.attr("data-player-id"), videoId, it.text()) }
}

// Mirrors updateVideoContainer() in the site's loader.js.
fun playerLink(playerId: String, answer: String): Link? {
    val url = answer.replace("&amp;", "&")
    return when {
        url.isEmpty() -> null
        url.endsWith(".mp4") || url.endsWith(".bin") -> Link.Direct("$url?u=0&b=0")
        playerId == "native" || playerId == "sendvid" -> Link.Direct(url)
        playerId == "url_drive" -> Link.Drive(url)
        playerId == "url_mega" -> Link.Mega("https://mega.nz/embed/$url")
        playerId == "token" -> Link.Blogger("https://www.blogger.com/video.g?token=AD6v5d$url")
        else -> Link.Embed(url)
    }
}

fun playerJsFiles(html: String): List<Pair<String, String>> {
    val files = PLAYERJS_FILE.find(html)?.groupValues?.get(1) ?: return emptyList()
    return PLAYERJS_ENTRY.findAll(files).map { it.groupValues[1] to it.groupValues[2] }.toList()
}

fun itagQuality(url: String): String? = when (url.toHttpUrlOrNull()?.queryParameter("itag")) {
    "18" -> "360p"
    "22" -> "720p"
    "37" -> "1080p"
    else -> null
}
