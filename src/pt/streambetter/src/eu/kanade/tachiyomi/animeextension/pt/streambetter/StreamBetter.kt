package eu.kanade.tachiyomi.animeextension.pt.streambetter

import android.app.Application
import android.util.Log
import androidx.preference.CheckBoxPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.Headers
import okhttp3.Request
import okhttp3.Response
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.net.URLEncoder

@Source
abstract class StreamBetter :
    AnimeHttpSource(),
    ConfigurableAnimeSource {
    override val supportsLatest = true

    private val prefs by lazy {
        Injekt.get<Application>().getSharedPreferences("source_$id", 0)
    }

    private val jsonHeaders: Headers
        get() = headers.newBuilder()
            .set("Accept", "application/json, text/plain, */*")
            .build()

    private val playerResolver by lazy { StreamBetterPlayerResolver(client) }

    override fun headersBuilder(): Headers.Builder = super.headersBuilder()
        .add("Referer", "$baseUrl/")
        .add("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        StreamBetterKind.entries.forEach { kind ->
            checkboxPreference(screen, kind.prefKey, kind.title, true)
        }
    }

    private fun checkboxPreference(
        screen: PreferenceScreen,
        key: String,
        title: String,
        defaultValue: Boolean,
    ) {
        CheckBoxPreference(screen.context).apply {
            this.key = key
            this.title = title
            setDefaultValue(defaultValue)
            setOnPreferenceChangeListener { _, newValue ->
                prefs.edit().putBoolean(key, newValue as Boolean).apply()
                true
            }
        }.also(screen::addPreference)
    }

    private fun selectedKinds(): Set<StreamBetterKind> = StreamBetterFilters.selectedKinds(
        anime = prefs.getBoolean(StreamBetterKind.ANIME.prefKey, true),
        series = prefs.getBoolean(StreamBetterKind.SERIES.prefKey, true),
        movie = prefs.getBoolean(StreamBetterKind.MOVIE.prefKey, true),
        dorama = prefs.getBoolean(StreamBetterKind.DORAMA.prefKey, true),
    )

    // ============================== Popular ===============================
    override suspend fun getPopularAnime(page: Int): AnimesPage {
        val kinds = selectedKinds()
        if (kinds.isEmpty()) return AnimesPage(emptyList(), false)
        val pages = kinds.map { kind ->
            val body = client.newCall(
                GET("$baseUrl/api/${kind.endpoint}?page=$page&limit=$PAGE_SIZE", jsonHeaders),
            ).awaitSuccess().use(::rawBody)
            kind to StreamBetterParser.parseCatalog(body, kind, page)
        }
        val items = interleave(pages.map { it.second.items }).distinctBy { it.tmdbId }
        val hasNext = pages.any { it.second.hasNextPage }
        Log.d(TAG, "popular page=$page kinds=${kinds.map { it.name }} items=${items.size} hasNext=$hasNext")
        return AnimesPage(items.map(::toSAnime), hasNext)
    }

    override fun popularAnimeRequest(page: Int): Request = throw UnsupportedOperationException()

    override fun popularAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException()

    // =============================== Latest ===============================
    override suspend fun getLatestUpdates(page: Int): AnimesPage {
        val kinds = selectedKinds()
        if (kinds.isEmpty()) return AnimesPage(emptyList(), false)
        val ids = loadIds()
        val body = client.newCall(
            GET("$baseUrl/api/recents?page=$page&limit=$RECENTS_PAGE_SIZE", jsonHeaders),
        ).awaitSuccess().use(::rawBody)
        val result = StreamBetterParser.parseRecents(body, kinds, ids)
        Log.d(TAG, "latest page=$page kinds=${kinds.map { it.name }} items=${result.items.size} hasNext=${result.hasNextPage}")
        return AnimesPage(result.items.map(::toSAnime), result.hasNextPage)
    }

    override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException()

    override fun latestUpdatesParse(response: Response): AnimesPage = throw UnsupportedOperationException()

    // =============================== Search ===============================
    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        if (query.isBlank() || page > 1) return AnimesPage(emptyList(), false)
        val kinds = selectedKinds()
        if (kinds.isEmpty()) return AnimesPage(emptyList(), false)
        val ids = loadIds()
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val body = client.newCall(
            GET("$baseUrl/api/search?q=$encoded", jsonHeaders),
        ).awaitSuccess().use(::rawBody)
        val items = StreamBetterParser.parseSearch(body, kinds, ids)
        Log.d(TAG, "search q=${query.trim()} kinds=${kinds.map { it.name }} items=${items.size}")
        return AnimesPage(items.map(::toSAnime), false)
    }

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request = throw UnsupportedOperationException()

    override fun searchAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException()

    // =========================== Anime Details ============================
    override fun animeDetailsRequest(anime: SAnime): Request {
        val path = normalizePath(anime.url)
        return GET("$baseUrl$path", headers)
    }

    override fun animeDetailsParse(response: Response): SAnime {
        val path = response.request.url.encodedPath
        val detail = StreamBetterParser.parseDetail(rawBody(response), path)
        Log.d(TAG, "detail path=$path movie=${detail.isMovie} seasons=${detail.seasons.size} status=${detail.status}")
        return toSAnime(detail, path)
    }

    // ============================== Episodes ==============================
    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> {
        val path = normalizePath(anime.url)
        val firstResponse = client.newCall(GET("$baseUrl$path", headers)).awaitSuccess()
        val canonicalPath = firstResponse.request.url.encodedPath
        val firstHtml = rawBody(firstResponse)
        val detail = StreamBetterParser.parseDetail(firstHtml, canonicalPath)
        val episodes = if (detail.isMovie) {
            val moviePath = detail.watchUrl ?: "/filme/${detail.tmdbId ?: return emptyList()}"
            listOf(
                StreamBetterEpisode(
                    name = "Filme",
                    episodeNumber = 1f,
                    dateUpload = 0L,
                    url = moviePath,
                    season = 0,
                    episode = 1,
                ),
            )
        } else {
            val seasons = detail.seasons.ifEmpty { listOf(1) }
            val all = coroutineScope {
                seasons.chunked(SEASON_CONCURRENCY).flatMap { chunk ->
                    chunk.map { season ->
                        async {
                            val initial = StreamBetterParser.parseSeasonEpisodes(firstHtml, season)
                            if (initial.isNotEmpty()) return@async initial
                            client.newCall(GET("$baseUrl$canonicalPath?t=$season", headers)).awaitSuccess().use { response ->
                                StreamBetterParser.parseSeasonEpisodes(rawBody(response), season)
                            }
                        }
                    }.awaitAll()
                }.flatten()
            }
            StreamBetterParser.sortDescending(all)
        }
        Log.d(
            TAG,
            "episodes path=$path movie=${detail.isMovie} seasons=${detail.seasons.size} count=${episodes.size} top=${episodes.firstOrNull()?.name}",
        )
        return episodes.map { episode ->
            SEpisode.create().apply {
                name = episode.name
                episode_number = episode.episodeNumber
                date_upload = episode.dateUpload
                setUrlWithoutDomain(episode.url)
            }
        }
    }

    override fun episodeListParse(response: Response): List<SEpisode> = emptyList()

    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()

    // ============================ Video Links =============================
    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        val watchPath = normalizePath(episode.url)
        val embedUrl = if (watchPath.startsWith("http")) watchPath else "$baseUrl$watchPath"
        Log.d(TAG, "resolve episode=${episode.name} url=$embedUrl")
        val streams = playerResolver.resolve(embedUrl)
        Log.d(TAG, "resolved streams=${streams.size} urls=${streams.map { it.url.take(160) }}")
        if (streams.isEmpty()) return emptyList()
        val videoHeaders = headers.newBuilder()
            .set("User-Agent", playerResolver.resolveUserAgent())
            .set("Referer", embedUrl)
            .set("Origin", baseUrl)
            .build()
        val videos = streams.map { stream ->
            Video(
                videoUrl = stream.url,
                videoTitle = stream.label,
                headers = videoHeaders,
            )
        }
        return videos.toHosterList()
    }

    override suspend fun getVideoList(hoster: Hoster): List<Video> = hoster.videoList.orEmpty()

    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()

    override fun getFilterList(): AnimeFilterList = AnimeFilterList()

    private suspend fun loadIds(): StreamBetterIds {
        cachedIds?.let { return it }
        val body = client.newCall(GET("$baseUrl/api/titles/ids", jsonHeaders)).awaitSuccess().use(::rawBody)
        return StreamBetterParser.parseIds(body).also { cachedIds = it }
    }

    @Volatile
    private var cachedIds: StreamBetterIds? = null

    private fun toSAnime(item: StreamBetterItem): SAnime = SAnime.create().apply {
        setUrlWithoutDomain("/titulo/${item.tmdbId}")
        title = item.title
        thumbnail_url = item.thumbnail
    }

    private fun toSAnime(detail: StreamBetterDetail, path: String): SAnime = SAnime.create().apply {
        setUrlWithoutDomain(path.substringBefore('?'))
        title = detail.title
        thumbnail_url = detail.thumbnail
        genre = detail.genres
        description = detail.description
        author = detail.author.orEmpty()
        status = detail.status
    }

    private fun normalizePath(url: String): String {
        val trimmed = url.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("/") -> trimmed
            else -> "/$trimmed"
        }
    }

    private fun rawBody(response: Response): String = response.use { it.body.string() }

    private fun interleave(lists: List<List<StreamBetterItem>>): List<StreamBetterItem> {
        if (lists.isEmpty()) return emptyList()
        val result = mutableListOf<StreamBetterItem>()
        val maxSize = lists.maxOfOrNull { it.size } ?: 0
        for (index in 0 until maxSize) {
            for (list in lists) {
                if (index < list.size) result.add(list[index])
            }
        }
        return result
    }

    companion object {
        private const val TAG = "STREAMBETTER_DEBUG"
        private const val PAGE_SIZE = 24
        private const val RECENTS_PAGE_SIZE = 100
        private const val SEASON_CONCURRENCY = 4
    }
}
