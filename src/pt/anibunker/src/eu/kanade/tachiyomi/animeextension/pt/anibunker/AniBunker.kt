package eu.kanade.tachiyomi.animeextension.pt.anibunker

import androidx.preference.PreferenceScreen
import aniyomi.lib.bloggerextractor.BloggerExtractor
import aniyomi.lib.googledriveextractor.GoogleDriveExtractor
import aniyomi.lib.megaextractor.MegaExtractor
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.utils.addListPreference
import keiyoushi.utils.bodyString
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonRequestBody
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response

@Source
abstract class AniBunker :
    AnimeHttpSource(),
    ConfigurableAnimeSource {

    override val supportsLatest = true

    private val preferences by getPreferencesLazy()

    override fun headersBuilder() = super.headersBuilder().add("Referer", "$baseUrl/")

    private val apiHeaders by lazy {
        headersBuilder()
            .add("Origin", baseUrl)
            .add("X-Requested-With", "XMLHttpRequest")
            .build()
    }

    private val bloggerExtractor by lazy { BloggerExtractor(client) }
    private val megaExtractor by lazy { MegaExtractor(client, headers) }
    private val driveExtractor by lazy { GoogleDriveExtractor(client, headers) }

    // ============================== Popular ===============================
    override suspend fun getPopularAnime(page: Int) = catalogPage(client.get("$baseUrl/animes?page=$page", headers))

    // =============================== Latest ===============================
    override suspend fun getLatestUpdates(page: Int) = catalogPage(client.get("$baseUrl/releases", headers))

    // =============================== Search ===============================
    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        // The section only exists on the home page, so it ignores the query and genre.
        if (filters.firstInstanceOrNull<SectionFilter>()?.isLatestDubs == true) {
            val dubs = client.get("$baseUrl/home", headers).asJsoup().latestDubs()
            return AnimesPage(dubs.map { it.toSAnime() }, false)
        }

        val url = "$baseUrl/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("g", filters.firstInstanceOrNull<GenreFilter>()?.value.orEmpty())
            .addQueryParameter("page", page.toString())
            .build()
        return catalogPage(client.get(url, headers))
    }

    override fun getFilterList() = AnimeFilterList(GenreFilter(), SectionFilter())

    private fun catalogPage(response: Response): AnimesPage {
        val document = response.asJsoup()
        val animes = document.catalogEntries().map { it.toSAnime() }
        return AnimesPage(animes, document.hasNextCatalogPage())
    }

    private fun Entry.toSAnime() = SAnime.create().also {
        it.url = path
        it.title = title
        it.thumbnail_url = cover
    }

    // =========================== Anime Details ============================
    override suspend fun getAnimeDetails(anime: SAnime): SAnime {
        val document = client.get(baseUrl + anime.url, headers).asJsoup()
        return SAnime.create().apply {
            url = anime.url
            initialized = true
            title = document.selectFirst(".perfil--header h1")!!.text()
            thumbnail_url = document.selectFirst("span.content-img img")?.absUrl("src")
            genre = document.select(".a--gender a").joinToString { it.text() }
            author = document.info("Criador Original")
            artist = document.info("Estúdios")
            description = document.selectFirst(".sinopse--display p")?.wholeText()?.trim()
            status = when (document.info("Status")?.lowercase()) {
                "finalizado" -> SAnime.COMPLETED
                "em lançamento", "lançamento", "em andamento" -> SAnime.ONGOING
                else -> SAnime.UNKNOWN
            }
        }
    }

    // ============================== Episodes ==============================
    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> {
        val config = client.get(baseUrl + anime.url, headers).asJsoup().episodeConfig()
            ?: return emptyList()

        val byTrack = config.tracks.map { track ->
            track.slug to allEpisodes(config.pageSize) { page ->
                val body = EpisodesRequest(config.id, track.value, page, config.pageSize.toString(), config.order)
                client.post("$baseUrl/php/geteps.php", apiHeaders, body.toJsonRequestBody()).parseAs()
            }
        }
        return mergeTracks(byTrack).map { it.toSEpisode(anime.url) }
    }

    private fun Episode.toSEpisode(animePath: String) = SEpisode.create().also {
        it.url = url(animePath)
        it.name = if (title.isEmpty()) "Episódio $number" else "Episódio $number - $title"
        it.episode_number = number.toFloatOrNull() ?: -1F
        it.scanlator = label
    }

    // =============================== Videos ===============================
    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        var failure: HttpException? = null
        val found = episodePages(episode.url, preferences.getString(PREF_AUDIO_KEY, PREF_AUDIO_DEFAULT)!!)
            .map { (audio, path) ->
                val players = try {
                    val response = client.get(baseUrl + path, headers)
                    // A redirect means this audio does not exist and the page is another one.
                    val samePage = response.request.url.encodedPath == path
                    response.asJsoup().players().takeIf { samePage }.orEmpty()
                } catch (e: HttpException) {
                    failure = e
                    emptyList()
                }
                audio to players
            }
            .filter { it.second.isNotEmpty() }
        if (found.isEmpty()) failure?.let { throw it }

        return found.flatMap { (audio, players) ->
            val prefix = when {
                found.size == 1 -> ""
                audio == "dublado" -> "Dub - "
                else -> "Sub - "
            }
            players.map { Hoster(hosterName = prefix + it.name, internalData = "${it.id}|${it.videoId}") }
        }
    }

    override suspend fun getVideoList(hoster: Hoster): List<Video> {
        val (playerId, videoId) = hoster.internalData.split('|')
        val form = FormBody.Builder()
            .add("player_id", playerId)
            .add("video_id", videoId)
            // repo-rules: allow hardcoded-user-agent - form field the site requires; the value is the app's own
            .add("user_agent", headers["User-Agent"].orEmpty())
            .build()
        val answer = client.post("$baseUrl/php/loader.php", apiHeaders, form).parseAs<PlayerDto>()
        if (!answer.success) return emptyList()

        val name = hoster.hosterName
        return when (val link = playerLink(playerId, answer.url.orEmpty())) {
            is Link.Direct -> {
                val label = listOfNotNull(name, itagQuality(link.url)).joinToString(" - ")
                listOf(Video(videoUrl = link.url, videoTitle = label, headers = headers))
            }
            is Link.Blogger -> bloggerExtractor.videosFromUrl(link.url, headers)
            is Link.Mega -> megaExtractor.videosFromUrl(link.url)
            is Link.Drive -> driveExtractor.videosFromUrl(link.id, name)
            is Link.Embed -> embedVideos(link.url, name)
            null -> emptyList()
        }
    }

    private suspend fun embedVideos(url: String, name: String): List<Video> {
        val response = client.get(url, headers)
        // The host redirects to a mirror that only serves the file with its own Referer.
        val videoHeaders = headersBuilder().set("Referer", response.request.url.toString()).build()
        return playerJsFiles(response.bodyString()).map { (quality, file) ->
            Video(videoUrl = file, videoTitle = "$name - $quality", headers = videoHeaders)
        }.reversed()
    }

    // ============================== Settings ==============================
    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        screen.addListPreference(
            key = PREF_AUDIO_KEY,
            default = PREF_AUDIO_DEFAULT,
            title = "Áudio preferido",
            summary = "%s",
            entries = listOf("Legendado", "Dublado"),
            entryValues = listOf("legendado", "dublado"),
        )
    }

    // ============================= Unused =================================
    override fun popularAnimeRequest(page: Int): Request = throw UnsupportedOperationException()
    override fun popularAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException()
    override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException()
    override fun latestUpdatesParse(response: Response): AnimesPage = throw UnsupportedOperationException()
    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request = throw UnsupportedOperationException()
    override fun searchAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException()
    override fun animeDetailsParse(response: Response): SAnime = throw UnsupportedOperationException()
    override fun episodeListParse(response: Response): List<SEpisode> = throw UnsupportedOperationException()
    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()
    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()
    override fun videoListParse(response: Response, hoster: Hoster): List<Video> = throw UnsupportedOperationException()

    companion object {
        private const val PREF_AUDIO_KEY = "preferred_audio"
        private const val PREF_AUDIO_DEFAULT = "legendado"
    }
}
