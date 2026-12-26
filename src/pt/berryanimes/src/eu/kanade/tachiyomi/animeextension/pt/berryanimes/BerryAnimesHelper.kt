package eu.kanade.tachiyomi.animeextension.pt.berryanimes

import keiyoushi.utils.parseAs
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal data class ParsedEpisodeInfo(
    val url: String,
    val name: String,
    val episodeNumber: Float,
    val scanlator: String?,
)

internal object BerryAnimesHelper {

    fun parseCardInfo(card: EpisodeCard): ParsedEpisodeInfo {
        val metaParts = card.meta?.split(" | ")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val seasonFromMeta = metaParts.firstOrNull { it.startsWith("T") }
        val epFromMeta = metaParts.firstOrNull { it.startsWith("E") }?.removePrefix("E")?.toFloatOrNull()
        val dubLegFromMeta = metaParts.filter { it == "Dub" || it == "Leg" }.joinToString(" / ") {
            if (it == "Dub") "Dublado" else "Legendado"
        }.ifEmpty { null }

        val matchHref = Regex("""/(\d+)-(\d+)-(?:episodio|episode)""", RegexOption.IGNORE_CASE).find(card.href)
            ?: Regex("""-t(\d+)-e(\d+)""", RegexOption.IGNORE_CASE).find(card.href.substringAfterLast("/"))
            ?: Regex("""(?:^|/)(\d+)-(\d+)""").find(card.href.substringAfterLast("/"))
        val seasonFromHref = matchHref?.groupValues?.get(1)
        val epFromHref = matchHref?.groupValues?.get(2)?.toFloatOrNull()
        val epFromTitle = Regex("""^(\d+(?:\.\d+)?)\.""").find(card.title.trim())?.groupValues?.get(1)?.toFloatOrNull()

        val season = when {
            seasonFromMeta != null -> seasonFromMeta
            card.season != null -> "T${card.season}"
            !seasonFromHref.isNullOrBlank() -> "T$seasonFromHref"
            else -> ""
        }

        val epNum = epFromMeta
            ?: card.number
            ?: epFromHref
            ?: epFromTitle
            ?: -1F

        val scanlator = dubLegFromMeta ?: when {
            card.hasDub == true && (card.hasSubtitles == true || card.subtitlesLabel?.isNotBlank() == true) -> "Dublado / Legendado"
            card.hasDub == true || card.dubLabel?.contains("Dub", ignoreCase = true) == true -> "Dublado"
            card.hasSubtitles == true || card.subtitlesLabel?.contains("Leg", ignoreCase = true) == true -> "Legendado"
            else -> null
        }

        val name = if (season.isNotEmpty()) "$season ${card.title}".trim() else card.title.trim()

        return ParsedEpisodeInfo(
            url = card.href,
            name = name,
            episodeNumber = epNum,
            scanlator = scanlator,
        )
    }

    fun parseSeasonsFromHtml(documentHtml: String, currentSeasonNumber: Int): List<Int> {
        val doc = Jsoup.parse(documentHtml)
        val otherSeasons = mutableSetOf<Int>()

        doc.select("button[role=option], button.AnimeDetail_seasonTrigger__MXufI, [aria-label=Temporada] button").forEach { btn ->
            val num = Regex("""Temporada\s+(\d+)""", RegexOption.IGNORE_CASE).find(btn.text())?.groupValues?.get(1)?.toIntOrNull()
            if (num != null && num != currentSeasonNumber) {
                otherSeasons.add(num)
            }
        }

        doc.select("a[href*=temporada=]").forEach { link ->
            val num = link.absUrl("href").toHttpUrlOrNull()?.queryParameter("temporada")?.toIntOrNull()
                ?: Regex("""[?&]temporada=(\d+)""").find(link.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
            if (num != null && num != currentSeasonNumber) {
                otherSeasons.add(num)
            }
        }

        return otherSeasons.sorted()
    }

    fun checkPlaybackAuthorization(watch: Watch) {
        check(watch.error == null) { "O site recusou a reprodução: ${watch.error}" }
        val ads = watch.ads
        if (ads?.adFree?.active != true) {
            check(ads?.required != true && ads?.mandatory != true && ads?.blocking != true) {
                "Este episódio exige anúncio no player oficial. A extensão não contorna essa etapa."
            }
        }
        check(watch.player != null) { "O site não disponibilizou o player para este episódio" }
    }

    private val PV_BANNER_REGEX = Regex(
        """^(.*/images/S/pv-target-images/[a-f0-9]+)/banner(\.[a-z0-9]+)(\?.*)?$""",
        RegexOption.IGNORE_CASE,
    )

    private val SERIES_PUBLIC_ID_REGEX = Regex(
        """/(?:series|movies?|animes?)/([^/?#]+)""",
        RegexOption.IGNORE_CASE,
    )

    private val NON_POSTER_PATH_MARKERS = listOf(
        "/banner.",
        "/banner-",
        "/episodes/",
        "/thumbnail.",
        "/backdrop",
        "image.tmdb.org/t/p/w1280/",
    )

    fun isNonPosterArtworkUrl(url: String?): Boolean {
        val value = url?.trim()?.lowercase().orEmpty()
        if (value.isEmpty()) return true
        return NON_POSTER_PATH_MARKERS.any { value.contains(it) }
    }

    fun isLikelyPosterCover(existingUrl: String?, detailBannerUrl: String?): Boolean {
        val existing = existingUrl?.trim()?.takeIf(String::isNotEmpty) ?: return false
        if (isNonPosterArtworkUrl(existing)) return false
        val detail = detailBannerUrl?.trim()?.takeIf(String::isNotEmpty)
        return detail == null || existing.substringBefore("?") != detail.substringBefore("?")
    }

    fun derivePosterFromBannerUrl(bannerUrl: String?): String? {
        val value = bannerUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val match = PV_BANNER_REGEX.find(value) ?: return null
        return "${match.groupValues[1]}/cover${match.groupValues[2]}${match.groupValues[3]}"
    }

    fun extractSeriesPublicId(pathOrUrl: String?): String? {
        val value = pathOrUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val path = value.toHttpUrlOrNull()?.encodedPath ?: value.substringBefore("?").substringBefore("#")
        return SERIES_PUBLIC_ID_REGEX.find(path)?.groupValues?.get(1)?.takeIf(String::isNotBlank)
    }

    private fun normalizeAnimePath(pathOrUrl: String): String {
        val path = (pathOrUrl.toHttpUrlOrNull()?.encodedPath ?: pathOrUrl.substringBefore("?").substringBefore("#"))
            .trim()
            .trimEnd('/')
        val withLeadingSlash = if (path.startsWith("/")) path else "/$path"
        return if (withLeadingSlash.startsWith("/pt-br/", ignoreCase = true)) {
            withLeadingSlash.lowercase()
        } else {
            "/pt-br${withLeadingSlash.lowercase()}"
        }
    }

    fun findMatchingCoverUrl(items: List<Card>, animeUrl: String, title: String? = null): String? {
        val validItems = items.filter { !isNonPosterArtworkUrl(it.coverUrl) }
        if (validItems.isEmpty()) return null

        val normalizedTarget = normalizeAnimePath(animeUrl)
        validItems.firstOrNull { normalizeAnimePath(it.detailsHref) == normalizedTarget }
            ?.let { return it.coverUrl }

        val targetPublicId = extractSeriesPublicId(animeUrl)
        if (targetPublicId != null) {
            validItems.firstOrNull { extractSeriesPublicId(it.detailsHref).equals(targetPublicId, ignoreCase = true) }
                ?.let { return it.coverUrl }
        }

        val normalizedTitle = title?.trim()?.takeIf(String::isNotEmpty)
        if (normalizedTitle != null) {
            val titleMatches = validItems.filter { it.title.trim().equals(normalizedTitle, ignoreCase = true) }
            if (titleMatches.size == 1) return titleMatches.single().coverUrl
        }

        return null
    }

    fun resolveDetailThumbnailUrl(
        existingThumbnailUrl: String?,
        detailImageUrl: String?,
        catalogCoverUrl: String? = null,
        allowBannerFallback: Boolean = false,
    ): String? {
        val catalog = catalogCoverUrl?.trim()?.takeIf { !isNonPosterArtworkUrl(it) }
        if (catalog != null) return catalog

        if (isLikelyPosterCover(existingThumbnailUrl, detailImageUrl)) {
            return existingThumbnailUrl!!.trim()
        }

        derivePosterFromBannerUrl(detailImageUrl)?.let { return it }

        val detail = detailImageUrl?.trim()?.takeIf(String::isNotEmpty)
        if (detail != null && !isNonPosterArtworkUrl(detail)) return detail

        val existing = existingThumbnailUrl?.trim()?.takeIf(String::isNotEmpty)
        if (existing != null) return existing

        return if (allowBannerFallback) detail else null
    }

    fun extractStructuredMetadata(doc: Document): Metadata? = doc.selectFirst("script[type=application/ld+json]")?.data()
        ?.parseAs<StructuredData>()?.graph?.firstOrNull { it.type in listOf("TVSeries", "Movie") }
}
