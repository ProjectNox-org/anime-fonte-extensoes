package eu.kanade.tachiyomi.animeextension.pt.muitohentai

import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale

@Source
abstract class MuitoHentai : ParsedAnimeHttpSource() {

    override val supportsLatest = true

    override fun headersBuilder(): Headers.Builder = super.headersBuilder()
        .add("Referer", "$baseUrl/")

    // ============================== Popular ===============================
    override fun popularAnimeRequest(page: Int) = GET("$baseUrl/ranking-hentais/?paginacao=$page", headers)

    override fun popularAnimeSelector() = "ul.ul_sidebar > li"

    override fun popularAnimeFromElement(element: Element) = SAnime.create().apply {
        thumbnail_url = element.selectFirst("div.zeroleft > a > img")?.imageUrl()
        val link = element.selectFirst("div.lefthentais > div > b:gt(0) > a.series")
            ?: element.selectFirst("a.series[href]")
            ?: error("Item popular sem link")
        setUrlWithoutDomain(link.absUrl("href").ifEmpty { link.attr("href") })
        title = link.text().trim()
    }

    override fun popularAnimeNextPageSelector() = "div.paginacao > a:contains(»)"

    // =============================== Latest ===============================
    override fun latestUpdatesRequest(page: Int) = if (page <= 1) {
        GET("$baseUrl/hentai/", headers)
    } else {
        GET("$baseUrl/hentai/$page/", headers)
    }

    override fun latestUpdatesSelector() = "div#archive-content > article.item.tvshows"

    override fun latestUpdatesFromElement(element: Element): SAnime {
        val card = parseSeriesCard(element, baseUrl)
        return SAnime.create().apply {
            url = card.url
            title = card.title
            thumbnail_url = card.thumbnailUrl
        }
    }

    override fun latestUpdatesNextPageSelector() = "div.paginacao > a:contains(»)"

    // =============================== Search ===============================
    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList) = GET(
        "$baseUrl/".toHttpUrl().newBuilder()
            .addPathSegment("buscar")
            .addPathSegment(query.trim())
            .apply { if (page > 1) addPathSegment(page.toString()) }
            .build()
            .toString(),
        headers,
    )

    override fun searchAnimeSelector() = "div#archive-content > article > div.poster"

    override fun searchAnimeFromElement(element: Element) = SAnime.create().apply {
        val link = element.selectFirst("a[href]") ?: error("Item de busca sem link")
        setUrlWithoutDomain(link.absUrl("href").ifEmpty { link.attr("href") })
        val img = element.selectFirst("img")
        title = img?.attr("alt")?.trim().orEmpty().ifEmpty { link.attr("title").trim() }
        thumbnail_url = img?.imageUrl()
    }

    override fun searchAnimeNextPageSelector() = "div.paginacao > a:contains(»)"

    // =========================== Anime Details ============================
    override fun animeDetailsParse(document: Document) = SAnime.create().apply {
        document.location().takeIf(String::isNotBlank)?.let { setUrlWithoutDomain(it) }
        val data = document.selectFirst("div.sheader > div.data")
        title = data?.selectFirst("h1")?.text()?.trim()
            ?: document.selectFirst("h1")?.text()?.trim()
            ?: error("Título não encontrado")
        genre = data?.selectFirst("div.sgeneros")?.children()
            ?.map { it.text().trim() }
            ?.filterNot { it.isEmpty() || it.contains(title, ignoreCase = true) }
            ?.distinct()
            ?.joinToString()
        description = data?.selectFirst("div#info1 > div.wp-content > p")?.text()?.trim()
            ?: document.selectFirst("div.wp-content > p")?.text()?.trim()
        thumbnail_url = extractDetailsPoster(document, baseUrl)
    }

    // ============================== Episodes ==============================
    override fun episodeListParse(response: Response) = super.episodeListParse(response).reversed()

    override fun episodeListSelector() = "article.item"

    override fun episodeFromElement(element: Element) = SEpisode.create().apply {
        val link = element.selectFirst("div.poster > div.season_m > a[href]")
            ?: element.selectFirst("a[href]")
            ?: error("Episódio sem link")
        setUrlWithoutDomain(link.absUrl("href").ifEmpty { link.attr("href") })
        val data = element.selectFirst("div.data")
        name = data?.selectFirst("h3")?.text()?.trim()
            ?.ifEmpty { link.attr("title").trim() }
            ?: link.text().trim()
        date_upload = data?.selectFirst("span")?.text()?.parseDate() ?: 0L
    }

    // ============================ Video Links =============================
    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        val episodeUrl = episode.url.let { if (it.startsWith("http")) it else "$baseUrl$it" }
        val doc = client.newCall(GET(episodeUrl, headers)).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Erro HTTP ${response.code} ao carregar episódio")
            }
            response.asJsoup()
        }
        val hosters = extractHosters(doc, baseUrl)
        if (hosters.isEmpty()) {
            throw IOException("Nenhum player disponível para este episódio")
        }
        return hosters
    }

    override suspend fun getVideoList(hoster: Hoster): List<Video> {
        val playerHeaders = headersBuilder().set("Referer", "$baseUrl/").build()
        val html = client.newCall(GET(hoster.hosterUrl, playerHeaders)).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Erro HTTP ${response.code} ao abrir player ${hoster.hosterName}")
            }
            response.body.string()
        }
        val doc = org.jsoup.Jsoup.parse(html, hoster.hosterUrl)
        val videos = mutableListOf<Video>()

        // 1. Direct <source> tags (skip pre-roll ads)
        for (sourceUrl in extractSourceUrls(doc, hoster.hosterUrl)) {
            val finalUrl = resolveFinalVideoUrl(sourceUrl, playerHeaders)
            videos += Video(
                videoUrl = finalUrl,
                videoTitle = "${hoster.hosterName} MP4",
                headers = playerHeaders,
            )
        }

        // 2. Embedded Blogger iframe (used by hd.php)
        if (videos.isEmpty()) {
            val bloggerUrl = if (hoster.hosterUrl.contains("blogger.com/video.g")) {
                hoster.hosterUrl
            } else {
                doc.selectFirst("iframe[src*=\"blogger.com/video.g\"]")?.absUrl("src")
            }
            if (!bloggerUrl.isNullOrBlank()) {
                val bloggerHtml = client.newCall(GET(bloggerUrl, playerHeaders)).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Erro HTTP ${response.code} ao carregar player Blogger")
                    }
                    response.body.string()
                }
                videos += extractBloggerVideos(bloggerHtml, playerHeaders)
            }
        }

        if (videos.isEmpty()) {
            throw IOException("Nenhum vídeo reproduzível encontrado em ${hoster.hosterName}")
        }
        return videos
    }

    private fun resolveFinalVideoUrl(sourceUrl: String, reqHeaders: Headers): String {
        val encoded = sourceUrl.replace(" ", "%20")
        val noRedirectClient = client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        return runCatching {
            noRedirectClient.newCall(GET(encoded, reqHeaders)).execute().use { response ->
                val location = response.header("Location")
                if (response.code in 300..399 && !location.isNullOrBlank()) {
                    val absolute = encoded.toHttpUrlOrNull()?.resolve(location)?.toString() ?: location
                    absolute.replace(" ", "%20")
                } else {
                    encoded
                }
            }
        }.getOrDefault(encoded)
    }

    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()

    override fun seasonListSelector(): String = throw UnsupportedOperationException()

    override fun seasonFromElement(element: Element): SAnime = throw UnsupportedOperationException()

    // ============================= Utilities ==============================
    private fun Element.imageUrl(): String? = absUrl("data-src")
        .ifEmpty { absUrl("src") }
        .ifEmpty { attr("data-src").ifEmpty { attr("src") } }
        .takeIf(String::isNotBlank)

    private fun String.parseDate(): Long = runCatching { DATE_FORMATTER.parse(this)?.time }
        .getOrNull() ?: 0L

    internal data class SeriesCard(
        val url: String,
        val title: String,
        val thumbnailUrl: String?,
    )

    internal companion object {
        private val DATE_FORMATTER by lazy {
            SimpleDateFormat("yyyy-MM-dd", Locale.US)
        }
        private val EPISODE_SUFFIX_REGEX = Regex("\\s+Epis[oó]dio\\s+\\d+$", RegexOption.IGNORE_CASE)
        private val BLOGGER_STREAM_REGEX = Regex(
            """"play_url"\s*:\s*"(https?:[^"]+)".*?"format_id"\s*:\s*(\d+)""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        )
        private val BLOGGER_URL_FALLBACK_REGEX = Regex("""https?://[^\s"'<>\\]*googlevideo\.com/videoplayback[^\s"'<>\\]*""")

        internal fun parseSeriesCard(element: Element, baseUrl: String): SeriesCard {
            val cleanBase = baseUrl.trimEnd('/')
            val link = element.selectFirst("div.data h3 a[href]")
                ?: element.selectFirst("div.poster a[href]")
                ?: element.selectFirst("a[href]")
                ?: error("Item recente sem link")
            val rawHref = link.absUrl("href").ifEmpty { link.attr("href") }
            val url = if (rawHref.startsWith(cleanBase)) {
                rawHref.removePrefix(cleanBase).ifEmpty { "/" }
            } else {
                rawHref.toHttpUrlOrNull()?.encodedPath ?: rawHref
            }
            val img = element.selectFirst("div.poster > img") ?: element.selectFirst("img")
            val title = element.selectFirst("div.data h3 a")?.text()?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: img?.attr("alt")?.replace(EPISODE_SUFFIX_REGEX, "")?.trim().orEmpty()
                    .ifEmpty { link.attr("title").trim() }
            val thumbnailUrl = img?.let {
                it.absUrl("data-src")
                    .ifEmpty { it.absUrl("src") }
                    .ifEmpty { it.attr("data-src").ifEmpty { it.attr("src") } }
                    .takeIf(String::isNotBlank)
            }
            return SeriesCard(url = url, title = title, thumbnailUrl = thumbnailUrl)
        }

        internal fun extractDetailsPoster(document: Document, baseUrl: String): String? {
            val cleanBase = baseUrl.trimEnd('/')
            val posterImg = document.selectFirst("div.sheader > div.poster > img")
            val fromPoster = posterImg?.let {
                it.absUrl("data-src")
                    .ifEmpty { it.absUrl("src") }
                    .ifEmpty { it.attr("data-src").ifEmpty { it.attr("src") } }
                    .trim()
            }?.takeIf(String::isNotBlank)
            if (fromPoster != null) {
                return if (fromPoster.startsWith("/")) "$cleanBase$fromPoster" else fromPoster
            }

            val fromOg = document.selectFirst("meta[property=\"og:image\"]")
                ?.attr("content")?.trim()?.takeIf(String::isNotBlank)
            if (fromOg != null) {
                return if (fromOg.startsWith("/")) "$cleanBase$fromOg" else fromOg
            }
            return null
        }

        internal fun extractHosters(doc: Document, baseUrl: String): List<Hoster> {
            val cleanBase = baseUrl.trimEnd('/')
            val seen = linkedSetOf<String>()
            val result = mutableListOf<Hoster>()
            for (iframe in doc.select("div.playex iframe[src]")) {
                val rawSrc = iframe.attr("src").trim()
                if (rawSrc.isEmpty()) continue
                val absSrc = when {
                    rawSrc.startsWith("http://") || rawSrc.startsWith("https://") -> rawSrc
                    rawSrc.startsWith("//") -> "https:$rawSrc"
                    rawSrc.startsWith("/") -> "$cleanBase$rawSrc"
                    else -> "$cleanBase/$rawSrc"
                }
                if (!seen.add(absSrc)) continue
                val name = when {
                    absSrc.contains("/players/p2") -> "P2"
                    absSrc.contains("hd.php") -> "HD"
                    absSrc.contains("blogger.com/video.g") -> "Blogger"
                    else -> "Player ${result.size + 1}"
                }
                result += Hoster(hosterUrl = absSrc, hosterName = name)
            }
            return result.sortedBy {
                when (it.hosterName) {
                    "P2" -> 0
                    "HD" -> 1
                    "Blogger" -> 2
                    else -> 3
                }
            }
        }

        internal fun extractSourceUrls(doc: Document, pageUrl: String): List<String> = doc.select("source[src]")
            .mapNotNull { el ->
                val raw = el.attr("src").trim()
                if (raw.isEmpty() || raw.contains("pre-roll", ignoreCase = true)) return@mapNotNull null
                when {
                    raw.startsWith("http://") || raw.startsWith("https://") -> raw
                    raw.startsWith("//") -> "https:$raw"
                    else -> pageUrl.toHttpUrlOrNull()?.resolve(raw)?.toString() ?: raw
                }
            }
            .distinct()

        internal fun extractBloggerVideos(html: String, reqHeaders: Headers): List<Video> {
            val unescaped = html
                .replace("&quot;", "\"")
                .replace("\\u003d", "=")
                .replace("\\u0026", "&")
                .replace("\\/", "/")
                .replace("&amp;", "&")
            val byStream = BLOGGER_STREAM_REGEX.findAll(unescaped)
                .mapNotNull { match ->
                    val url = match.groupValues[1]
                    if (url.contains("youtube.googleapis.com")) return@mapNotNull null
                    val label = when (match.groupValues[2]) {
                        "18" -> "Blogger 360p"
                        "22" -> "Blogger 720p"
                        "37" -> "Blogger 1080p"
                        else -> "Blogger (${match.groupValues[2]})"
                    }
                    Video(videoUrl = url, videoTitle = label, headers = reqHeaders)
                }
                .distinctBy { it.videoUrl }
                .sortedByDescending {
                    when {
                        it.videoTitle.contains("1080") -> 3
                        it.videoTitle.contains("720") -> 2
                        it.videoTitle.contains("360") -> 1
                        else -> 0
                    }
                }
                .toList()
            if (byStream.isNotEmpty()) return byStream

            return BLOGGER_URL_FALLBACK_REGEX.findAll(unescaped)
                .map { it.value }
                .distinct()
                .map { Video(videoUrl = it, videoTitle = "Blogger", headers = reqHeaders) }
                .toList()
        }
    }
}
