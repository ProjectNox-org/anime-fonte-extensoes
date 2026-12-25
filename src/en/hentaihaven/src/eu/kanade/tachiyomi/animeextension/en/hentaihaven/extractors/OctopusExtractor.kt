package eu.kanade.tachiyomi.animeextension.en.hentaihaven.extractors

import aniyomi.lib.hlsdash.HlsDashServer
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import keiyoushi.network.get
import keiyoushi.utils.bodyString
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/**
 * Builds one [Video] per quality of the Octopus VP9/CMAF stream. Each variant is handed to the
 * player as a DASH manifest by [HlsDashServer] so that seeking works.
 */
class OctopusExtractor(private val client: OkHttpClient) {

    suspend fun extractOctopusStream(
        sourceUrl: String,
        episodeUrl: String,
        preferredSubtitleLang: String = "en",
    ): List<Video> {
        val masterUrl = sourceUrl.toHttpUrl().let { url ->
            if (url.pathSegments.lastOrNull() == "playlist.m3u8") {
                url.newBuilder()
                    .setPathSegment(url.pathSize - 1, "playlist_vp9.m3u8")
                    .build()
            } else {
                url
            }
        }
        val videoHeaders = buildCdnHeaders(episodeUrl)

        val lines = client.get(masterUrl, videoHeaders).bodyString().lines()
        val subtitles = parseSubtitleTracks(masterUrl, lines, preferredSubtitleLang)

        val audioGroups = lines
            .map { it.trim() }
            .filter { it.startsWith("#EXT-X-MEDIA:") }
            .map { parseAttributes(it) }
            .filter { it["TYPE"] == "AUDIO" && !it["URI"].isNullOrEmpty() }
            .groupBy { it["GROUP-ID"] }

        val videos = mutableListOf<Video>()
        var streamInfo: Map<String, String>? = null
        for (raw in lines) {
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXT-X-STREAM-INF:") -> streamInfo = parseAttributes(line)
                line.startsWith("#") -> Unit
                else -> {
                    val info = streamInfo ?: continue
                    streamInfo = null
                    val videoUrl = masterUrl.resolve(line)?.toString() ?: continue
                    val audioUrl = selectAudio(masterUrl, audioGroups[info["AUDIO"]] ?: audioGroups.values.flatten())
                    videos += Video(
                        videoTitle = info["RESOLUTION"]?.substringAfter('x')?.toIntOrNull()?.let { "${it}p" } ?: "Auto",
                        videoUrl = HlsDashServer.register(client, videoHeaders, videoUrl, audioUrl),
                        headers = videoHeaders,
                        subtitleTracks = subtitles,
                    )
                }
            }
        }
        return videos
    }

    private fun selectAudio(masterUrl: HttpUrl, group: List<Map<String, String>>?): String? {
        val rendition = group?.firstOrNull { it["DEFAULT"] == "YES" }
            ?: group?.firstOrNull { it["AUTOSELECT"] == "YES" }
            ?: group?.firstOrNull()
        return rendition?.get("URI")?.let { masterUrl.resolve(it)?.toString() }
    }

    private fun parseAttributes(line: String): Map<String, String> = ATTRIBUTE_REGEX
        .findAll(line.substringAfter(':'))
        .associate { it.groupValues[1] to it.groupValues[2].removeSurrounding("\"") }

    private fun buildCdnHeaders(episodeUrl: String): Headers {
        val origin = episodeUrl.toHttpUrl().let { "${it.scheme}://${it.host}" }
        return Headers.Builder()
            .add("Referer", episodeUrl)
            .add("Origin", origin)
            .add("Accept-Encoding", "identity")
            .add("Cache-Control", "no-transform")
            .add("Accept", "application/x-mpegURL, application/vnd.apple.mpegurl, */*;q=0.8")
            .build()
    }

    companion object {
        private val ATTRIBUTE_REGEX = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

        private val SUBTITLE_LABELS = mapOf(
            "pt" to "Português",
            "en" to "English",
            "es" to "Español",
            "fr" to "Français",
            "de" to "Deutsch",
            "it" to "Italiano",
            "ja" to "日本語",
            "ko" to "한국어",
            "ru" to "Русский",
            "zh" to "中文",
            "ar" to "العربية",
            "id" to "Bahasa Indonesia",
            "tr" to "Türkçe",
            "pl" to "Polski",
            "vi" to "Tiếng Việt",
            "th" to "ไทย",
            "uk" to "Українська",
        )

        internal fun parseSubtitleTracks(
            masterUrl: HttpUrl,
            lines: List<String>,
            preferredLang: String = "en",
        ): List<Track> {
            val normalizedPref = preferredLang.lowercase().substringBefore('-').ifEmpty { "en" }
            val secondaryPref = if (normalizedPref == "pt") "en" else "pt"
            val parsed = lines
                .map { it.trim() }
                .filter { it.startsWith("#EXT-X-MEDIA:") }
                .map { line ->
                    ATTRIBUTE_REGEX.findAll(line.substringAfter(':'))
                        .associate { it.groupValues[1] to it.groupValues[2].removeSurrounding("\"") }
                }
                .filter { it["TYPE"] == "SUBTITLES" && !it["URI"].isNullOrEmpty() }
                .mapNotNull { attrs ->
                    val resolvedUrl = masterUrl.resolve(attrs["URI"]!!)?.toString() ?: return@mapNotNull null
                    val code = attrs["LANGUAGE"].orEmpty().lowercase().substringBefore('-')
                    val label = SUBTITLE_LABELS[code] ?: attrs["NAME"].orEmpty().ifBlank { code.uppercase() }
                    Triple(code, label, Track(resolvedUrl, label))
                }
                .distinctBy { it.third.url }

            if (parsed.isEmpty()) {
                return listOfNotNull(masterUrl.resolve("s/en.vtt")?.let { Track(it.toString(), "English") })
            }

            return parsed
                .sortedWith(
                    compareBy<Triple<String, String, Track>>(
                        {
                            when (it.first) {
                                normalizedPref -> 0
                                secondaryPref -> 1
                                else -> 2
                            }
                        },
                        { it.second },
                    ),
                )
                .map { it.third }
        }
    }
}
