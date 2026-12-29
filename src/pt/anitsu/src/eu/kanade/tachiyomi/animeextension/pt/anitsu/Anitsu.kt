package eu.kanade.tachiyomi.animeextension.pt.anitsu

import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.HttpException
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.network.rateLimit
import keiyoushi.utils.addListPreference
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import kotlinx.serialization.SerializationException
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

@Source
abstract class Anitsu :
    AnimeHttpSource(),
    ConfigurableAnimeSource {
    private val preferences by getPreferencesLazy()

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        screen.addListPreference(
            key = "versions",
            default = "group",
            title = "Organização das versões",
            summary = "%s • Atualize os episódios após mudar esta opção.",
            entries = listOf("Agrupar por episódio", "Exibir separadamente"),
            entryValues = listOf("group", "separate"),
        )
        screen.addListPreference(
            key = "quality",
            default = "best",
            title = "Qualidade preferida",
            summary = "%s",
            entries = listOf("Maior disponível", "1080p", "720p"),
            entryValues = listOf("best", "1080", "720"),
        )
        screen.addListPreference(
            key = "audio",
            default = "auto",
            title = "Áudio dos episódios",
            summary = "%s • Se o arquivo não identificar os idiomas, escolha a faixa pelo número.",
            entries = listOf("Automático", "Português", "Japonês", "Inglês", "Espanhol", "Faixa 1", "Faixa 2", "Faixa 3", "Faixa 4"),
            entryValues = listOf("auto", "por", "jpn", "eng", "spa", "1", "2", "3", "4"),
        )
    }

    override val supportsLatest = false
    override val client by lazy { network.client.newBuilder().rateLimit(1).build() }

    override fun headersBuilder() = super.headersBuilder().set("Referer", "$baseUrl/")

    private suspend fun catalog(page: Int, query: String) = listingRequest {
        client.get(catalogUrl(page, query), ensureSuccess = false)
    }.use {
        if (!it.isSuccessful) throw HttpException(it.code)
        it.parseAs<Catalog>()
    }

    override suspend fun getPopularAnime(page: Int) = results(page, "")

    private suspend fun results(page: Int, query: String): AnimesPage {
        val result = catalog(page, query)
        return AnimesPage(result.visible().map { it.toAnime() }, result.hasNext(page))
    }

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        val url = query.toHttpUrlOrNull() ?: return results(page, query)
        val folder = url.takeIf { it.host == baseUrl.toHttpUrl().host }?.queryParameter("path")
        return AnimesPage(listOfNotNull(folder?.let { findSeries(it) }), false)
    }

    private suspend fun findSeries(folder: String): SAnime? {
        val result = catalog(1, folder.substringAfterLast('/'))
        return result.visible().find { it.folder == folder }?.toAnime()
    }

    override suspend fun getAnimeDetails(anime: SAnime) = findSeries(anime.url) ?: anime.apply { initialized = true }

    override fun getAnimeUrl(anime: SAnime) = cloudUrl(baseUrl, anime.url).toString()

    // Keep episode URLs stable. A library entry can be played without a fresh listing.
    @Volatile
    private var subtitlesByFolder = emptyMap<String, List<String>>()

    private suspend fun directory(folder: String) = listingRequest {
        client.get(cloudUrl("$baseUrl/api/files", folder), cacheControl = CacheControl.FORCE_NETWORK, ensureSuccess = false)
    }

    private suspend fun optionalFiles(folder: String): List<FileItem> = try {
        directory(folder).use {
            if (it.isSuccessful) it.parseAs<Directory>().files else emptyList()
        }
    } catch (_: IOException) {
        emptyList()
    } catch (_: SerializationException) {
        emptyList()
    }

    private suspend fun subtitleTracks(path: String): List<Track> {
        val folder = path.substringBeforeLast('/')
        val files = subtitlesByFolder[folder] ?: buildList {
            for (file in optionalFiles(folder)) {
                val child = "$folder/${file.name}"
                if (file.isDirectory && isSubtitleFolder(file.name)) {
                    for (sub in optionalFiles(child)) {
                        if (!sub.isDirectory && isSubtitle(sub.name)) add("$child/${sub.name}")
                    }
                } else if (!file.isDirectory && isSubtitle(file.name)) {
                    add(child)
                }
            }
        }
        return externalSubtitles("$baseUrl/api/preview", path, files).map { (url, label) -> Track(url, label) }
    }

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> {
        val dates = mutableMapOf<String, Long>()
        val subtitles = mutableMapOf<String, MutableList<String>>()
        val pending = ArrayDeque<String>()
        pending.add(anime.url)
        while (pending.isNotEmpty()) {
            val path = pending.removeFirst()
            val files = if (isSubtitleFolder(path)) {
                optionalFiles(path)
            } else {
                directory(path).use {
                    if (locked(it.code)) return emptyList()
                    if (!it.isSuccessful) throw HttpException(it.code)
                    it.parseAs<Directory>().files
                }
            }
            val local = subtitles.getOrPut(path) { mutableListOf() }
            for (file in files) {
                val child = "$path/${file.name}"
                if (file.isDirectory) {
                    pending.add(child)
                } else if (isSubtitle(file.name)) {
                    local.add(child)
                    if (isSubtitleFolder(path)) subtitles[path.substringBeforeLast('/')]?.add(child)
                } else if (isVideo(file.name)) {
                    dates[child.removePrefix("${anime.url}/")] = fileTime(file.modified)
                }
            }
        }
        subtitlesByFolder = subtitles
        val grouped = preferences.getString("versions", "group") == "group"
        val episodes = groupVersions(dates.keys.toList(), grouped, anime.title).map { files ->
            SEpisode.create().apply {
                url = episodePath(anime.url, files)
                name = groupTitle(files, anime.title)
                // With -1 the host guesses from the display name, including dates and codec numbers.
                episode_number = groupNumber(files, anime.title) ?: 0f
                date_upload = files.maxOf { dates.getValue(it) }
            }
        }
        return episodes.sortedWith(
            compareByDescending<SEpisode> { seasonNumber(it.name) ?: 0 }
                .thenByDescending { it.episode_number }
                .thenByDescending { naturalKey(it.name) },
        )
    }

    override fun getEpisodeUrl(episode: SEpisode) = cloudUrl(baseUrl, videoPaths(episode.url).first().substringBeforeLast('/')).toString()

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        val paths = orderedVersions(videoPaths(episode.url), preferences.getString("quality", "best"))
        if (paths.size == 1) {
            val video = resolveVideo(Video(videoTitle = episode.name, internalData = paths.single())) ?: return emptyList()
            return listOf(video).toHosterList()
        }
        val labels = versionLabels(paths)
        return paths.mapIndexed { index, path ->
            Video(
                videoTitle = labels[index],
                resolution = videoResolution(path),
                preferred = index == 0,
                internalData = path,
                initialized = false,
            )
        }.toHosterList()
    }

    override suspend fun resolveVideo(video: Video): Video? {
        val url = cloudUrl("$baseUrl/api/preview", video.internalData)
        val probe = headersBuilder().set("Range", "bytes=0-0").build()
        // MPV runs outside OkHttp. Reuse the authenticated request without the probe range.
        val playback = client.get(url, probe, CacheControl.FORCE_NETWORK, ensureSuccess = false).use {
            if (locked(it.code) || it.code == 404 || it.code == 416) return null
            if (!it.isSuccessful) throw HttpException(it.code)
            val sent = it.networkResponse?.request ?: return null
            playbackHeaders(sent, url) ?: return null
        }
        return video.copy(
            videoUrl = url.toString(),
            headers = playback,
            subtitleTracks = subtitleTracks(video.internalData),
            mpvArgs = audioOptions(preferences.getString("audio", "auto")),
            initialized = true,
        )
    }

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
}
