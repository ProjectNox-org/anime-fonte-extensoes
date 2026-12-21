package eu.kanade.tachiyomi.animeextension.pt.darkmahou

import android.util.Log
import eu.kanade.tachiyomi.animeextension.pt.darkmahou.extractors.DarkMahouExtractor
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.multisrc.animestream.AnimeStream
import keiyoushi.annotation.Source
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

@Source
abstract class DarkMahou : AnimeStream() {
    override fun headersBuilder() = super.headersBuilder().add("Referer", baseUrl)

    override val animeListUrl by lazy { "$baseUrl/animes" }

    // =============================== Search ===============================
    override fun searchAnimeFromElement(element: Element): SAnime = SAnime.create().apply {
        setUrlWithoutDomain(element.attr("abs:href"))
        title = element.selectFirst("div.tt span.ntitle")!!.ownText()
        thumbnail_url = element.selectFirst("img")?.getImageUrl()
    }

    // ============================== Filters ===============================
    override val fetchFilters = false

    override val filtersSelector = "form.filters  > div.filter > ul"

    // ============================== Episodes ==============================
    override fun episodeListSelector() = "div.mctnx div.soraddl"

    override fun episodeListParse(document: Document): List<SEpisode> = super.episodeListParse(document).reversed()

    override fun episodeFromElement(element: Element): SEpisode = SEpisode.create().apply {
        element.selectFirst(".sorattl h3")!!.text().let {
            name = it
            episode_number = it.substringAfterLast(" ").toFloatOrNull() ?: 0F
            setUrlWithoutDomain(
                element.ownerDocument()!!.location()
                    .toHttpUrl()
                    .newBuilder()
                    .fragment(it)
                    .toString(),
            )
        }
    }

    // ============================ Video Links =============================
    override val prefQualityValues = listOf("1080p", "720p", "480p", "360p", "240p")

    private val darkmahouExtractor by lazy { DarkMahouExtractor(client, headers) }

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        Log.i(name, "fetchHosterList -> URL => ${episode.url} || Name => ${episode.name}")
        return darkmahouExtractor.videosFromUrl(episode.url).sortVideos().toHosterList()
    }

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> = hoster.videoList.orEmpty().sortVideos()
}
