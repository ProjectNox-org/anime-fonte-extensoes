package eu.kanade.tachiyomi.animeextension.pt.anistream

import android.app.Application
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import keiyoushi.annotation.Source
import keiyoushi.utils.parseAs
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

@Source
abstract class Anistream :
    AnimeHttpSource(),
    ConfigurableAnimeSource {

    private val apiUrl = "https://api.anistream.biz"

    private val preferences by lazy {
        Injekt.get<Application>().getSharedPreferences("source_$id", 0)
    }

    private val account by lazy { AnistreamAccount(client, headers, apiUrl, preferences) }

    override val supportsLatest = true

    override fun headersBuilder() = super.headersBuilder()
        .set("Origin", baseUrl)
        .set("Referer", "$baseUrl/")

    // Catálogo

    override fun popularAnimeRequest(page: Int) = GET(catalogUrl(page, "CommunityRating"), headers)

    override fun popularAnimeParse(response: Response) = response.parseCatalog()

    override fun latestUpdatesRequest(page: Int) = GET(catalogUrl(page, "DateCreated"), headers)

    override fun latestUpdatesParse(response: Response) = response.parseCatalog()

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val sort = filters.filterIsInstance<SortFilter>().firstOrNull()
        val url = catalogUrl(page, sort?.sortBy ?: "DateCreated", sort?.sortOrder ?: "Descending")
            .newBuilder()

        if (query.isNotBlank()) {
            url.addQueryParameter("searchTerm", query.trim())
        }
        filters.filterIsInstance<StatusFilter>().firstOrNull()?.value
            ?.let { url.addQueryParameter("seriesStatus", it) }
        filters.filterIsInstance<YearFilter>().firstOrNull()?.value
            ?.let { url.addQueryParameter("years", it) }
        filters.filterIsInstance<GenreFilter>().firstOrNull()?.values
            ?.forEach { url.addQueryParameter("genres", it) }

        return GET(url.build().toString(), headers)
    }

    override fun searchAnimeParse(response: Response) = response.parseCatalog()

    private fun catalogUrl(page: Int, sortBy: String, sortOrder: String = "Descending"): HttpUrl = "$apiUrl/app/items".toHttpUrl().newBuilder()
        .addQueryParameter("limit", PAGE_SIZE.toString())
        .addQueryParameter("startIndex", ((page - 1) * PAGE_SIZE).toString())
        .addQueryParameter("recursive", "true")
        .addQueryParameter("enableTotalRecordCount", "true")
        .addQueryParameter("sortBy", sortBy)
        .addQueryParameter("sortOrder", sortOrder)
        .addQueryParameter("fields", "Genres,Overview,ProductionYear,CommunityRating,PremiereDate")
        .addQueryParameter("includeItemTypes", "Series")
        .addQueryParameter("includeItemTypes", "Movie")
        .build()

    private fun Response.parseCatalog(): AnimesPage {
        val dto = parseAs<ItemListEnvelope>().data
            ?: throw IOException("Catálogo temporariamente indisponível")
        val hasNext = dto.items.isNotEmpty() && dto.startIndex + dto.items.size < dto.total
        return AnimesPage(dto.items.map(::toAnime), hasNext)
    }

    private fun toAnime(item: ItemDto) = SAnime.create().apply {
        url = itemPath(item)
        title = item.name
        thumbnail_url = item.posterUrl()
        background_url = item.backdropUrl()
        description = item.overview
        genre = item.genres.joinToString()
        status = statusOf(item.status)
    }

    // Detalhes

    override fun animeDetailsRequest(anime: SAnime) = mediaInfoRequest(anime.url.itemId())

    override fun animeDetailsParse(response: Response): SAnime {
        val item = response.mediaInfo()
        return SAnime.create().apply {
            url = itemPath(item)
            title = item.name
            thumbnail_url = item.posterUrl()
            background_url = item.backdropUrl()
            description = item.overview?.takeIf(String::isNotBlank)
            genre = item.genres.joinToString()
            status = statusOf(item.status)
            fetch_type = FetchType.Episodes
            initialized = true
        }
    }

    // Temporadas e episódios

    override fun seasonListRequest(anime: SAnime) = GET("$apiUrl/app/seasons?mediaId=${anime.url.itemId()}", headers)

    override fun seasonListParse(response: Response): List<SAnime> = response.parseAs<ItemArrayEnvelope>().data.orEmpty().map { season ->
        SAnime.create().apply {
            url = "/season/${season.id}"
            title = season.name
            season_number = (season.indexNumber ?: 1).toDouble()
            thumbnail_url = season.seriesPrimaryImageTag?.let {
                "$MEDIA_URL/Items/${season.seriesId}/Images/Primary?tag=$it"
            }
            fetch_type = FetchType.Episodes
            initialized = true
        }
    }

    override fun episodeListRequest(anime: SAnime): Request = if (anime.url.startsWith("/movie/")) {
        mediaInfoRequest(anime.url.itemId())
    } else {
        GET(
            "$apiUrl/app/items?parentId=${anime.url.itemId()}&recursive=true&includeItemTypes=Episode" +
                "&sortBy=SortName&sortOrder=Ascending&limit=500&fields=Overview,PremiereDate",
            headers,
        )
    }

    override fun episodeListParse(response: Response): List<SEpisode> {
        val request = response.request.url.toString()
        if (request.contains("/app/mediaInfo")) {
            val movie = response.mediaInfo()
            return listOf(
                SEpisode.create().apply {
                    url = "/video/${movie.id}"
                    name = "Filme"
                    episode_number = 1f
                },
            )
        }

        // The proxy answers either {data:{Items:[...]}} (database) or {data:[...]} (redis cache).
        val body = response.body.string()
        val items = runCatching { body.parseAs<ItemListEnvelope>().data?.items }
            .getOrNull()
            ?: body.parseAs<ItemArrayEnvelope>().data

        return items.orEmpty().map { episode ->
            SEpisode.create().apply {
                url = "/video/${episode.id}"
                name = episodeLabel(episode)
                episode_number = (episode.indexNumber ?: 0).toFloat()
                date_upload = parseDate(episode.premiereDate)
                summary = episode.overview?.takeIf(String::isNotBlank)
            }
        }
    }

    // Reprodução

    override fun hosterListRequest(episode: SEpisode) = mediaInfoRequest(episode.url.itemId())

    override fun hosterListParse(response: Response): List<Hoster> {
        if (account.token == null) throw IOException(LOGIN_REQUIRED)
        val item = response.mediaInfo()
        if (item.mediaSources.isEmpty()) {
            throw IOException("Este episódio não possui vídeo disponível")
        }
        return listOf(Hoster(hosterName = "Anistream", hosterUrl = "/video/${item.id}"))
    }

    override fun videoListRequest(hoster: Hoster): Request {
        val itemId = hoster.hosterUrl.itemId()
        if (playbackMode() == "hls") {
            val token = account.token ?: throw IOException(LOGIN_REQUIRED)
            val uid = account.userId ?: throw IOException(LOGIN_REQUIRED)
            val payload = buildJsonObject {
                put("UserId", uid)
                put("MaxStreamingBitrate", maxBitrate())
                put("StartTimeTicks", 0)
                put("IsPlayback", true)
                put("AutoOpenLiveStream", true)
                put("EnableDirectPlay", false)
                put("EnableDirectStream", true)
                put("EnableTranscoding", true)
                put("AllowVideoStreamCopy", true)
                put("AllowAudioStreamCopy", true)
                put("DeviceProfile", DEVICE_PROFILE)
            }
            return POST(
                "$MEDIA_URL/Items/$itemId/PlaybackInfo?userId=$uid&PlaySessionId=${sessionId()}",
                account.authorizedHeaders(token),
                payload.toString().toRequestBody(JSON),
            )
        }
        return mediaInfoRequest(itemId)
    }

    override fun videoListParse(response: Response, hoster: Hoster): List<Video> {
        if (response.code == 401 || response.code == 403) throw IOException(LOGIN_EXPIRED)
        val itemId = hoster.hosterUrl.itemId()
        val dto = if (playbackMode() == "hls") {
            response.parseAs<PlaybackInfoDto>()
        } else {
            PlaybackInfoDto(response.mediaInfo().mediaSources)
        }
        val source = dto.mediaSources.firstOrNull()
            ?: throw IOException("Este episódio não possui vídeo disponível")
        val subtitles = subtitleTracks(itemId, source)

        val video = if (playbackMode() == "hls") {
            val token = account.token ?: throw IOException(LOGIN_REQUIRED)
            val hlsUrl = source.transcodingUrl?.toAbsolute()
                ?: throw IOException("O servidor não disponibilizou o vídeo deste episódio em HLS. Tente o modo Direct.")
            Video(
                videoUrl = hlsUrl,
                videoTitle = "HLS",
                resolution = videoStream(source)?.height,
                subtitleTracks = subtitles,
                headers = account.authorizedHeaders(token),
                initialized = true,
            )
        } else {
            val token = account.token ?: throw IOException(LOGIN_REQUIRED)
            Video(
                videoUrl = "$MEDIA_URL/Videos/$itemId/stream?static=true&MediaSourceId=${source.id}&api_key=$token",
                videoTitle = "Direct (${(source.container ?: "mkv").uppercase()})",
                resolution = videoStream(source)?.height,
                subtitleTracks = subtitles,
                headers = account.authorizedHeaders(token),
                initialized = true,
            )
        }
        return listOf(video)
    }

    private fun mediaInfoRequest(itemId: String) = GET("$apiUrl/app/mediaInfo?mediaId=$itemId", headers)

    private fun Response.mediaInfo(): ItemDto {
        val body = body?.string().orEmpty()
        return body.parseAs<ItemEnvelope>().data
            ?: throw IOException("Não foi possível carregar este item")
    }

    private fun subtitleTracks(itemId: String, source: MediaSourceDto): List<Track> {
        val token = account.token ?: return emptyList()
        val preferred = preferences.getString("subtitle_track", "ass") ?: "ass"
        if (preferred == "off") return emptyList()

        val portuguese = source.mediaStreams.filter {
            it.type == "Subtitle" && it.language.equals("por", ignoreCase = true) && it.codec != null
        }
        // ASS costuma trazer diálogos completos com estilo; SRT é a faixa padrão do site.
        val ordered = portuguese.sortedByDescending {
            if (preferred == "srt") it.codec == "subrip" else it.codec == "ass"
        }

        return ordered.mapIndexed { index, stream ->
            val extension = when (stream.codec) {
                "subrip" -> "srt"
                "ass", "ssa" -> "ass"
                "webvtt" -> "vtt"
                else -> "srt"
            }
            val label = if (index == 0) "Português" else "Português (${extension.uppercase()})"
            Track(
                url = "$MEDIA_URL/Videos/$itemId/${source.id}/Subtitles/${stream.index}/Stream.$extension?api_key=$token",
                lang = label,
            )
        }
    }

    private fun videoStream(source: MediaSourceDto) = source.mediaStreams.firstOrNull { it.type == "Video" }

    private fun playbackMode() = preferences.getString("playback_mode", "direct") ?: "direct"

    private fun maxBitrate(): Long = when (preferences.getString("max_bitrate", "auto")) {
        "1080" -> 8_000_000L
        "720" -> 4_000_000L
        "480" -> 1_500_000L
        else -> 120_000_000L
    }

    // URLs web

    override fun getAnimeUrl(anime: SAnime): String = when {
        anime.url.startsWith("/season/") -> "$baseUrl/series/season/${anime.url.itemId()}"
        anime.url.startsWith("/movie/") -> "$baseUrl/movies/${anime.url.itemId()}"
        else -> "$baseUrl/series/${anime.url.itemId()}"
    }

    override fun getEpisodeUrl(episode: SEpisode): String = "$baseUrl/episode/${episode.url.itemId()}"

    // Filtros e preferências

    override fun getFilterList() = AnimeFilterList(
        SortFilter(),
        StatusFilter(),
        YearFilter(),
        GenreFilter(),
    )

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        account.addPreferences(screen)

        ListPreference(screen.context).apply {
            key = "playback_mode"
            title = "Modo de reprodução"
            entries = arrayOf("Direct (arquivo original)", "HLS (transcodificado)")
            entryValues = arrayOf("direct", "hls")
            summary = "%s"
            setDefaultValue("direct")
        }.also(screen::addPreference)

        ListPreference(screen.context).apply {
            key = "max_bitrate"
            title = "Qualidade máxima (HLS)"
            entries = arrayOf("Automática", "1080p", "720p", "480p")
            entryValues = arrayOf("auto", "1080", "720", "480")
            summary = "%s"
            setDefaultValue("auto")
        }.also(screen::addPreference)

        ListPreference(screen.context).apply {
            key = "subtitle_track"
            title = "Legenda em português"
            entries = arrayOf("ASS (estilizada, padrão)", "SRT (simples)", "Desativada")
            entryValues = arrayOf("ass", "srt", "off")
            summary = "%s"
            setDefaultValue("ass")
        }.also(screen::addPreference)
    }

    private fun String.toAbsolute(): String = if (startsWith("http")) this else "$MEDIA_URL$this"

    private fun String.itemId(): String = substringAfterLast('/')

    private fun itemPath(item: ItemDto) = if (item.type == "Movie") "/movie/${item.id}" else "/item/${item.id}"

    private fun statusOf(status: String?): Int = when (status) {
        "Continuing" -> SAnime.ONGOING
        "Ended" -> SAnime.COMPLETED
        else -> SAnime.UNKNOWN
    }

    private fun episodeLabel(episode: ItemDto): String {
        val number = episode.indexNumber ?: return episode.name
        val name = episode.name
        return if (name.startsWith("Episódio", ignoreCase = true)) name else "Episódio $number - $name"
    }

    private fun parseDate(date: String?): Long {
        val value = date?.substringBefore('T')?.trim().orEmpty()
        if (value.isEmpty()) return 0
        return runCatching { DATE_FORMAT.parse(value)?.time }.getOrNull() ?: 0L
    }

    private companion object {
        const val PAGE_SIZE = 24
        val DATE_FORMAT: SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val JSON = "application/json".toMediaType()
        val DEVICE_PROFILE = PlaybackDeviceProfile.PROFILE

        fun sessionId(): String = UUID.randomUUID().toString().replace("-", "")
    }
}
