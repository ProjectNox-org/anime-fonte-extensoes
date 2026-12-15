package eu.kanade.tachiyomi.animeextension.pt.atlasanime

import android.util.Log
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import keiyoushi.annotation.Source
import okhttp3.Headers
import okhttp3.Request
import okhttp3.Response
import java.net.URLDecoder
import java.net.URLEncoder

@Source
abstract class Atlasanime : AnimeHttpSource() {
    override val supportsLatest = true

    private val apiBase get() = "https://player.atlasanime.com.br"

    private val jsonHeaders: Headers
        get() = headers.newBuilder().set("Accept", "application/json").build()

    override fun headersBuilder(): Headers.Builder = super.headersBuilder()
        .add("Referer", "$baseUrl/")
        .add("Accept-Language", "pt-BR")

    // ============================== Popular ===============================
    override fun popularAnimeRequest(page: Int): Request = GET("$apiBase/api/animefire-catalogo?inicio=1", headers)

    override fun popularAnimeParse(response: Response): AnimesPage {
        val home = AtlasAnimeParser.parseHome(rawBody(response))
        Log.d(TAG, "popular=${home.popular.size}")
        return AnimesPage(home.popular.map(::toSAnime), false)
    }

    // =============================== Latest ===============================
    override fun latestUpdatesRequest(page: Int): Request = GET("$apiBase/api/animefire-catalogo?inicio=1", headers)

    override fun latestUpdatesParse(response: Response): AnimesPage {
        val home = AtlasAnimeParser.parseHome(rawBody(response))
        Log.d(TAG, "latest=${home.latest.size}")
        return AnimesPage(home.latest.map(::toSAnime), false)
    }

    // =============================== Search ===============================
    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        if (query.isBlank()) return AnimesPage(emptyList(), false)
        return client.newCall(searchAnimeRequest(page, query, filters))
            .awaitSuccess()
            .use(::searchAnimeParse)
    }

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return GET("$baseUrl/catalogo?busca=$encoded&pagina=$page", jsonHeaders)
    }

    override fun searchAnimeParse(response: Response): AnimesPage {
        val page = response.request.url.queryParameter("pagina")?.toIntOrNull() ?: 1
        val result = AtlasAnimeParser.parseSearch(rawBody(response), page)
        Log.d(TAG, "search page=$page items=${result.items.size} hasNext=${result.hasNextPage}")
        return AnimesPage(result.items.map(::toSAnime), result.hasNextPage)
    }

    // =========================== Anime Details ============================
    override fun animeDetailsRequest(anime: SAnime): Request {
        val path = anime.url.substringBefore('?').let { if (it.startsWith("/")) it else "/$it" }
        return GET("$baseUrl$path", headers)
    }

    override fun animeDetailsParse(response: Response): SAnime {
        val publicPath = response.request.url.encodedPath
        val detail = AtlasAnimeParser.parseDetail(rawBody(response), publicPath)
        return toSAnime(detail)
    }

    // ============================== Episodes ==============================
    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> {
        val publicPath = anime.url.substringBefore('?').let { if (it.startsWith("/")) it else "/$it" }
        var internalId = queryValue(anime.url, "internal")
        var kind = queryValue(anime.url, "kind").orEmpty()
        if (internalId.isNullOrBlank()) {
            val detail = client.newCall(GET("$baseUrl$publicPath", headers))
                .awaitSuccess()
                .use { AtlasAnimeParser.parseDetail(rawBody(it), publicPath) }
            internalId = detail.internalId
            if (kind.isBlank()) kind = detail.format
        }
        val body = client.newCall(
            GET(
                "$apiBase/api/animefire-episodios?anime=${URLEncoder.encode(internalId, "UTF-8")}&arte=1",
                headers,
            ),
        ).awaitSuccess().use(::rawBody)
        val isMovie = kind.contains("Filme", ignoreCase = true)
        val episodes = AtlasAnimeParser.parseEpisodes(body, internalId, isMovie)
        Log.d(TAG, "episodes internal=$internalId movie=$isMovie count=${episodes.size}")
        return episodes.map { ep ->
            SEpisode.create().apply {
                name = ep.name
                episode_number = ep.episodeNumber
                date_upload = 0L
                scanlator = ep.scanlator
                setUrlWithoutDomain(
                    "/episode?anime=${URLEncoder.encode(ep.internalId, "UTF-8")}" +
                        "&ep=${URLEncoder.encode(ep.key, "UTF-8")}",
                )
            }
        }
    }

    override fun episodeListParse(response: Response): List<SEpisode> = emptyList()

    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()

    // ============================ Video Links =============================
    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        val internalId = queryValue(episode.url, "anime") ?: return emptyList()
        val epKey = queryValue(episode.url, "ep") ?: return emptyList()
        val body = client.newCall(
            GET(
                "$apiBase/api/fontes?anime=${URLEncoder.encode(internalId, "UTF-8")}" +
                    "&episodio=${URLEncoder.encode(epKey, "UTF-8")}",
                headers,
            ),
        ).awaitSuccess().use(::rawBody)
        val sources = AtlasAnimeParser.parseSources(body, apiBase)
        Log.d(TAG, "fontes internal=$internalId ep=$epKey hls=${sources.size}")
        if (sources.isEmpty()) return emptyList()
        val videos = sources.map { source ->
            val videoUrl = selectPlayableHls(source.url)
            Log.d(TAG, "hls ${source.title} -> $videoUrl")
            Video(
                videoUrl = videoUrl,
                videoTitle = source.title,
                headers = headers,
            )
        }
        return videos.toHosterList()
    }

    private suspend fun selectPlayableHls(url: String): String = runCatching {
        val master = client.newCall(GET(url, headers)).awaitSuccess().use(::rawBody)
        AtlasAnimeParser.selectAvcVariant(master, url) ?: url
    }.getOrDefault(url)

    override suspend fun getVideoList(hoster: Hoster): List<Video> = hoster.videoList.orEmpty()

    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()

    override fun getFilterList(): AnimeFilterList = AnimeFilterList()

    private fun toSAnime(item: AtlasItem): SAnime = SAnime.create().apply {
        setUrlWithoutDomain("/anime/${item.id}")
        title = item.title
        thumbnail_url = item.thumbnail
    }

    private fun toSAnime(detail: AtlasDetail): SAnime = SAnime.create().apply {
        val path = detail.publicPath.substringBefore('?').ifBlank { "/anime/${detail.internalId}" }
        val query = "internal=${URLEncoder.encode(detail.internalId, "UTF-8")}" +
            "&kind=${URLEncoder.encode(detail.format, "UTF-8")}"
        setUrlWithoutDomain("$path?$query")
        title = detail.title
        thumbnail_url = detail.thumbnail
        genre = detail.genres
        description = detail.description
        author = detail.author
        status = if (detail.format.contains("Filme", ignoreCase = true)) {
            SAnime.COMPLETED
        } else {
            SAnime.UNKNOWN
        }
    }

    private fun rawBody(response: Response): String = response.use { it.body.string() }

    private fun queryValue(url: String, key: String): String? {
        val query = url.substringAfter('?', "")
        if (query.isBlank()) return null
        val raw = query.split('&')
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter('=')
            ?: return null
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }

    companion object {
        private const val TAG = "ATLASANIME_DEBUG"
    }
}
