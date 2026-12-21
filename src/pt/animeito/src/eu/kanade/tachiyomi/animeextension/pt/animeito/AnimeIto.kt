package eu.kanade.tachiyomi.animeextension.pt.animeito

import eu.kanade.tachiyomi.animeextension.pt.animeito.extractors.AnimeItoExtractor
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.animestream.AnimeStream
import keiyoushi.network.get
import keiyoushi.utils.useAsJsoup
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

class AnimeIto : AnimeStream() {
    override val lang = "pt-BR"
    override val name = "Animeito"
    override val baseUrl = "https://animesonline.io"
    override fun headersBuilder() = super.headersBuilder().add("Referer", baseUrl)

    // ============================ Filters =================================
    override val fetchFilters = false

    override fun getFilterList() = AnimeFilterList(
        OrderFilter(),
        StatusFilter(),
        TypeFilter(),
        SubFilter(),
        GenresFilter(GENRES_LIST),
    )

    // ============================ Requests ================================
    override fun popularAnimeUrl(page: Int): String = "$animeListUrl/?order=popular&page=$page"

    override fun latestUpdatesUrl(page: Int): String = "$animeListUrl/?order=update&page=$page"

    override fun searchAnimeUrl(page: Int, query: String, filters: AnimeFilterList): String {
        if (query.isNotBlank()) {
            return "$baseUrl/page/$page/?s=$query"
        }

        val url = "$animeListUrl/".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())

        for (filter in filters) {
            when (filter) {
                is OrderFilter -> {
                    val order = filter.toUriPart()
                    if (order.isNotBlank()) url.addQueryParameter("order", order)
                }
                is StatusFilter -> {
                    val status = filter.toUriPart()
                    if (status.isNotBlank()) url.addQueryParameter("status", status)
                }
                is TypeFilter -> {
                    val type = filter.toUriPart()
                    if (type.isNotBlank()) url.addQueryParameter("type", type)
                }
                is SubFilter -> {
                    val sub = filter.toUriPart()
                    if (sub.isNotBlank()) url.addQueryParameter("sub", sub)
                }
                is GenresFilter -> {
                    filter.state.filter { it.state }.forEach {
                        url.addQueryParameter("genre[]", it.value)
                    }
                }
                else -> {}
            }
        }

        return url.build().toString()
    }

    // ============================ Selectors ===============================
    override fun searchAnimeSelector() = "div.catalog-grid article.catalog-card a, article.catalog-card a, div.listupd article a.tip"

    override fun searchAnimeFromElement(element: Element): SAnime = SAnime.create().apply {
        setUrlWithoutDomain(element.attr("abs:href"))
        title = element.selectFirst("div.catalog-card-info h2, h2, div.tt, div.ttl")?.text()
            ?: element.attr("title")
        thumbnail_url = element.selectFirst("img")?.getImageUrl()
    }

    override fun searchAnimeNextPageSelector(): String = "nav.catalog-pagination a[rel=next], a[rel=next], div.pagination a.next, div.hpage > a.r"

    // ========================== Anime Details =============================
    override fun animeDetailsParse(document: Document): SAnime {
        val ficha = document.selectFirst("div.clean-anime-ficha")
            ?: return super.animeDetailsParse(document)

        return SAnime.create().apply {
            setUrlWithoutDomain(document.location())
            title = document.selectFirst(animeTitleSelector)?.text().orEmpty()
            thumbnail_url = document.selectFirst("div.clean-anime-poster img, $animeThumbnailSelector")?.getImageUrl()
            genre = ficha.select(animeGenresSelector).eachText().joinToString()

            val statusText = ficha.selectFirst(".clean-anime-status-label")?.text()
            status = parseStatus(statusText)

            artist = ficha.selectFirst("dl.clean-anime-facts dt:contains(Estúdio) + dd, dl.clean-anime-facts div:has(dt:contains(Estúdio)) dd")?.text()
            author = ficha.selectFirst("details.clean-anime-details dt:contains(Produtores) + dd, details.clean-anime-details div:has(dt:contains(Produtores)) dd")?.text()

            description = buildString {
                getAnimeDescription(document)?.also {
                    append("$it\n\n")
                }

                ficha.selectFirst(".clean-anime-alternative")?.ownText()
                    ?.takeIf(String::isNotBlank)
                    ?.also { append("$animeAltNamePrefix$it\n") }

                ficha.select("dl.clean-anime-facts > div, details.clean-anime-details dl > div").forEach { item ->
                    val label = item.selectFirst("dt")?.text()
                    val value = item.selectFirst("dd")?.text()
                    if (!label.isNullOrBlank() && !value.isNullOrBlank()) {
                        append("$label: $value\n")
                    }
                }
            }
        }
    }

    // ============================ Video Links =============================
    override val prefQualityValues = listOf("1080p", "720p", "480p", "360p", "240p")

    override fun videoListSelector() = "ul.tabs_videos li"

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> = hosterListParse(client.get(baseUrl + episode.url).useAsJsoup())

    override fun hosterListParse(document: Document): List<Hoster> {
        val episodeUrl = document.location()
        return document.select(videoListSelector()).map { element ->
            Hoster(
                hosterUrl = episodeUrl,
                hosterName = element.text(),
                internalData = element.attr("value").ifBlank { element.attr("data-src") },
            )
        }
    }

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val url = getHosterUrl(hoster.internalData)
        return getVideoList(url, hoster.hosterName, hoster.hosterUrl)
    }

    private val animeitoExtractor by lazy { AnimeItoExtractor(client, headers) }

    private suspend fun getVideoList(url: String, name: String, episodeUrl: String): List<Video> = when {
        // Embed = googlevideo/blogger MP4; Prime = HLS (.image segments via m3u8server)
        "anidrive.click" in url || "anidrive" in url -> animeitoExtractor.videosFromUrl(url, name.trim(), episodeUrl)
        else -> emptyList()
    }
}
