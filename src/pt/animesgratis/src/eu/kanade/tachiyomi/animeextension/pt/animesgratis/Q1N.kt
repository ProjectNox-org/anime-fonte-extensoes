package eu.kanade.tachiyomi.animeextension.pt.animesgratis

import android.util.Base64
import android.util.Log
import aniyomi.lib.bloggerextractor.BloggerExtractor
import aniyomi.lib.filemoonextractor.FilemoonExtractor
import aniyomi.lib.m3u8server.M3u8Integration
import aniyomi.lib.mixdropextractor.MixDropExtractor
import aniyomi.lib.streamtapeextractor.StreamTapeExtractor
import aniyomi.lib.streamwishextractor.StreamWishExtractor
import eu.kanade.tachiyomi.animeextension.pt.animesgratis.extractors.EmbedPlayerExtractor
import eu.kanade.tachiyomi.animeextension.pt.animesgratis.extractors.NoaExtractor
import eu.kanade.tachiyomi.animeextension.pt.animesgratis.extractors.RuplayExtractor
import eu.kanade.tachiyomi.animeextension.pt.animesgratis.extractors.UniversalExtractor
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.dooplay.DooPlay
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import keiyoushi.annotation.Source
import keiyoushi.utils.parallelCatchingFlatMapBlocking
import keiyoushi.utils.useAsJsoup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Source
abstract class Q1N : DooPlay() {
    private val tag by lazy { javaClass.simpleName }
    private val json = Json { ignoreUnknownKeys = true }

    override val dateFormatter by lazy {
        SimpleDateFormat("dd/MM/yy", Locale("pt", "BR"))
    }

    // ============================== Popular ===============================
    override fun popularAnimeSelector() = "div.items.featured article div.poster"
    override fun popularAnimeUrl(page: Int): String = "$baseUrl/animes/"

    // =============================== Latest ===============================
    override val latestUpdatesPath = "episodio"

    // =============================== Search ===============================
    override fun searchAnimeSelector() = "div.result-item article div.thumbnail > a"
    override fun searchAnimeFromElement(element: Element) = popularAnimeFromElement(element)

    override fun latestUpdatesParse(document: Document): AnimesPage {
        val items = document.select(latestUpdatesSelector())
        val animes = items.parallelCatchingFlatMapBlocking { element ->
            runCatching { listOf(latestAnimeFromElement(element)) }.getOrDefault(emptyList())
        }.distinctBy(SAnime::url)
        return AnimesPage(
            animes,
            document.selectFirst(latestUpdatesNextPageSelector()) != null,
        )
    }

    private fun latestAnimeFromElement(element: Element): SAnime {
        val episodeUrl = element.selectFirst("div.data a[href]")?.attr("href")
            ?: element.selectFirst("a[href]")?.attr("href")
            ?: return popularAnimeFromElement(element)
        val animeUrl = episodeUrl.toHttpUrlOrNull()?.let { pageUrl ->
            pageUrl.encodedPath.substringAfter("/episodio/")
                .trim('/')
                .substringBeforeLast("-episodio-")
                .takeIf(String::isNotBlank)
                ?.let { "$baseUrl/animes/$it/" }
        } ?: return popularAnimeFromElement(element)

        latestAnimeCache[animeUrl]?.let { return it }
        val anime = runCatching {
            client.newCall(GET(animeUrl, headers)).execute().use { animeDetailsParse(it.useAsJsoup()) }
        }.getOrElse {
            runCatching {
                client.newCall(GET(episodeUrl, headers)).execute().use {
                    animeDetailsParse(resolveRealAnimeDocBlocking(it.useAsJsoup()))
                }
            }.getOrElse { return popularAnimeFromElement(element) }
        }
        latestAnimeCache.putIfAbsent(animeUrl, anime)
        return latestAnimeCache[animeUrl] ?: anime
    }

    // =========================== Anime Details ============================
    override val additionalInfoSelector = "div.wp-content"

    override fun animeDetailsParse(document: Document): SAnime {
        val sheader = document.selectFirst("div.sheader")!!
        return SAnime.create().apply {
            setUrlWithoutDomain(document.location())
            sheader.selectFirst("div.poster img")!!.let {
                thumbnail_url = it.getImageUrl()
                title = it.attr("alt").ifEmpty {
                    sheader.selectFirst("div.data > h1")!!.text()
                }
            }

            genre = sheader.select("div.data div.sgeneros > a")
                .eachText()
                .joinToString()

            document.selectFirst("div#info")?.let { info ->
                description = buildString {
                    append(document.getDescription())
                    additionalInfoItems.forEach {
                        info.getInfo(it)?.let(::append)
                    }
                }
            }
        }
    }

    // ============================== Episodes ==============================
    override fun getSeasonEpisodes(season: Element): List<SEpisode> {
        val seasonName = season.selectFirst("span.se-t")?.text()
        return season.select(episodeListSelector()).mapNotNull { element ->
            runCatching {
                if (seasonName.isNullOrBlank()) {
                    episodeFromElement(element)
                } else {
                    episodeFromElement(element, seasonName)
                }
            }.onFailure { e -> Log.e(tag, "Failed to parse episode element", e) }.getOrNull()
        }
    }

    private fun episodeFromElement(element: Element) = SEpisode.create().apply {
        val href = element.selectFirst("a[href]")!!
        setUrlWithoutDomain(href.attr("href"))
        val episodeName = href.ownText().trim()
        episode_number = element.selectFirst("div.numerando")
            ?.text()
            ?.let(episodeNumberRegex::find)
            ?.groupValues
            ?.last()
            ?.toFloatOrNull()
            ?: episodeName.substringAfter(" ").toFloatOrNull()
            ?: 0F
        name = episodeName
        date_upload = element.selectFirst(episodeDateSelector)
            ?.text()
            ?.toDate() ?: 0L
    }

    // ============================ Video Links =============================
    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val document = client.newCall(GET(baseUrl + episode.url, headers))
            .awaitSuccess()
            .useAsJsoup()
        val players = document.select("ul#playeroptionsul li")
            .filterNot { extractPlayerUrl(it)?.contains("/off/", ignoreCase = true) == true }
            .distinctBy { extractPlayerUrl(it) ?: "player:${it.attr("data-nume")}" }
        return players.mapNotNull { player ->
            val name = player.selectFirst("span.title")?.text()?.trim().orEmpty()
            val url = extractPlayerUrl(player) ?: return@mapNotNull null
            Hoster(
                hosterUrl = url,
                hosterName = name.ifBlank { "Player" },
                internalData = name,
            )
        }
    }

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> = getPlayerVideos(hoster.hosterUrl, hoster.internalData.ifBlank { hoster.hosterName })
        .let(m3u8Integration::processVideoList)
        .sortVideos()

    override val prefQualityValues = arrayOf("360p", "480p", "720p", "1080p")
    override val prefQualityEntries = prefQualityValues

    private val ruplayExtractor by lazy { RuplayExtractor(client) }
    private val noaExtractor by lazy { NoaExtractor(client, headers) }
    private val embedPlayerExtractor by lazy { EmbedPlayerExtractor(client, headers) }
    private val m3u8Integration by lazy { M3u8Integration(client) }
    private val bloggerExtractor by lazy { BloggerExtractor(client) }
    private val filemoonExtractor by lazy { FilemoonExtractor(client) }
    private val streamTapeExtractor by lazy { StreamTapeExtractor(client) }
    private val streamWishExtractor by lazy { StreamWishExtractor(client, headers) }
    private val mixDropExtractor by lazy { MixDropExtractor(client) }
    private val universalExtractor by lazy { UniversalExtractor(client) }
    private val latestAnimeCache = ConcurrentHashMap<String, SAnime>()

    private suspend fun getPlayerVideos(url: String, name: String): List<Video> {
        val lower = name.lowercase()

        val extractor = when {
            "ruplay" in lower -> "Ruplay"
            "streamwish" in lower -> "StreamWish"
            "filemoon" in lower -> "Filemoon"
            "mixdrop" in lower -> "MixDrop"
            "streamtape" in lower -> "StreamTape"
            "noa" in lower || "mdplayer" in lower || "/antivirus2/" in url || "/antivirus3/" in url || "alibabacdn.net" in url ->
                "EmbedPlayer"
            "doflix.net" in url -> "EmbedPlayer"
            "/player/" in url || "blogger.com" in url -> "Blogger"
            "abyssplayer.com" in url || "aniplay" in lower -> "Unsupported"
            else -> "Unknown"
        }
        var videos = when (extractor) {
            "Ruplay" -> ruplayExtractor.videosFromUrl(url)
            "StreamWish" -> streamWishExtractor.videosFromUrl(url)
            "Filemoon" -> filemoonExtractor.videosFromUrl(url)
            "MixDrop" -> mixDropExtractor.videoFromUrl(url)
            "StreamTape" -> streamTapeExtractor.videosFromUrl(url)
            "EmbedPlayer" -> embedPlayerExtractor.videosFromUrl(url, name)
            "Blogger" -> bloggerExtractor.videosFromUrl(url, headers)
            else -> emptyList()
        }
        if (videos.isEmpty() && extractor != "Unknown" && extractor != "Unsupported") {
            videos = universalExtractor.videosFromUrl(url, headers, name)
        } else if (videos.isEmpty() && extractor == "Unknown") {
            videos = universalExtractor.videosFromUrl(url, headers, name)
        }
        return videos
    }

    private fun extractPlayerUrl(player: Element): String? {
        val playerId = player.attr("data-nume")
        val iframe = player.root().selectFirst("div#source-player-$playerId iframe") ?: return null
        val sourceUrl = iframe.tryGetAttr("data-litespeed-src", "src")?.takeIf(String::isNotBlank) ?: return null
        return resolvePlayerSourceUrl(sourceUrl)
    }

    private fun resolvePlayerSourceUrl(sourceUrl: String): String? {
        val httpUrl = sourceUrl.toHttpUrlOrNull() ?: return null
        return when {
            "/aviso/" in sourceUrl -> httpUrl.queryParameter("url")
            httpUrl.queryParameter("auth") != null -> decodeAuthPlayerUrl(httpUrl.queryParameter("auth"))
            else -> sourceUrl
        }
    }

    private fun decodeAuthPlayerUrl(auth: String?): String? = runCatching {
        if (auth.isNullOrBlank()) return null
        val content = json.decodeFromString<JsonObject>(String(Base64.decode(auth, Base64.DEFAULT)))
        content["url"]?.jsonPrimitive?.content?.takeIf(String::isNotBlank)
    }.getOrNull()

    // ============================== Filters ===============================
    override fun genresListUrl(): String = popularAnimeUrl(0)
    override fun genresListSelector() = "div.filter > div.select:first-child option:not([disabled])"

    override fun genresListParse(document: Document): Array<Pair<String, String>> {
        val items = document.select(genresListSelector()).map {
            val name = it.text()
            val value = it.attr("value").substringAfter("$baseUrl/")
            Pair(name, value)
        }.toTypedArray()

        return if (items.isEmpty()) {
            items
        } else {
            arrayOf(Pair(selectFilterText, "")) + items
        }
    }

    // ============================= Utilities ==============================
    private fun resolveRealAnimeDocBlocking(document: Document): Document {
        if (!document.location().contains("/episodio/")) return document

        return document.selectFirst("div.pag_episodes div.item > a:has(i.fa-th)")?.let {
            client.newCall(GET(it.attr("href"), headers)).execute()
                .use { response -> response.useAsJsoup() }
        } ?: document
    }

    override suspend fun getRealAnimeDoc(document: Document): Document {
        if (!document.location().contains("/episodio/")) return document

        return document.selectFirst("div.pag_episodes div.item > a:has(i.fa-th)")?.let {
            client.newCall(GET(it.attr("href"), headers)).awaitSuccess()
                .useAsJsoup()
        } ?: document
    }

    @Suppress("SameParameterValue")
    private fun Element.tryGetAttr(vararg attributeKeys: String): String? = attributeKeys.firstOrNull { hasAttr(it) }
        ?.let { attr(it) }

    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(videoSortPrefKey, videoSortPrefDefault)!!
        return sortedWith(
            compareBy(
                { it.videoTitle.contains(quality) },
                { REGEX_QUALITY.find(it.videoTitle)?.groupValues?.get(1)?.toIntOrNull() ?: 0 },
            ),
        ).reversed()
    }

    companion object {
        private val REGEX_QUALITY by lazy { Regex("""(\d+)p""") }
    }
}
