package eu.kanade.tachiyomi.animeextension.pt.hypetv

import android.app.Application
import android.content.SharedPreferences
import android.text.InputType
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import keiyoushi.annotation.Source
import keiyoushi.utils.bodyString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request
import okhttp3.Response
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.net.URLEncoder

/**
 * HypeTv is an IPTV player, not a catalog: its own terms state that it "plays the lists you add
 * yourself" and that it does not host, sell or indicate any list. So there is nothing to scrape.
 * This source drives the same model: the user supplies an M3U link or Xtream Codes credentials,
 * and the extension lists that playlist's channels, movies and series.
 */
@Source
abstract class HypeTv :
    AnimeHttpSource(),
    ConfigurableAnimeSource {

    override val supportsLatest = true

    private val prefs: SharedPreferences by lazy {
        Injekt.get<Application>().getSharedPreferences("source_$id", 0)
    }

    // Playlist is parsed once and reused until it expires or the settings change.
    private val cacheLock = Any()
    private var cacheKey = ""
    private var cacheStamp = 0L
    private var cacheEntries: List<Entry> = emptyList()

    private enum class Kind(val prefix: String) {
        LIVE("l"),
        VOD("v"),
        SERIES("s"),
    }

    private class Entry(
        val token: String,
        val id: String,
        val kind: Kind,
        val title: String,
        val cover: String,
        val group: String,
        val summary: String,
        val directUrl: String,
        val extension: String,
        val added: Long,
    )

    private class Pending(val name: String, val group: String, val logo: String)

    // region playlist loading

    private suspend fun loadPlaylist(): List<Entry> {
        val key = configKey()
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            if (key == cacheKey && cacheEntries.isNotEmpty() && now - cacheStamp < CACHE_TTL_MS) {
                return cacheEntries
            }
        }

        val entries = if (mode() == MODE_XTREAM) loadXtream() else loadM3u(m3uUrl())
        synchronized(cacheLock) {
            cacheKey = key
            cacheEntries = entries
            cacheStamp = now
        }
        return entries
    }

    private fun configKey(): String = listOf(mode(), m3uUrl(), server(), user(), pass(), "${showLive()}|${showVod()}|${showSeries()}").joinToString("|")

    private suspend fun loadM3u(url: String): List<Entry> {
        if (url.isBlank()) return emptyList()
        val text = client.newCall(GET(url, headers)).awaitSuccess().use { it.bodyString() }
        return parseM3u(text)
    }

    private fun parseM3u(text: String): List<Entry> {
        val out = LinkedHashMap<String, Entry>()
        var pending: Pending? = null

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            when {
                line.startsWith("#EXTINF:") -> {
                    pending = Pending(
                        name = line.substringAfterLast(',', "").trim(),
                        group = tagValue(line, "group-title"),
                        logo = tagValue(line, "tvg-logo"),
                    )
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    val info = pending ?: continue
                    val token = "m:$line"
                    out.putIfAbsent(
                        token,
                        Entry(
                            token = token,
                            id = token,
                            kind = Kind.VOD,
                            title = info.name.ifBlank { line.substringAfterLast('/') },
                            cover = info.logo,
                            group = info.group,
                            summary = "",
                            directUrl = line,
                            extension = "",
                            added = 0,
                        ),
                    )
                    pending = null
                }
            }
        }
        return out.values.toList()
    }

    private fun tagValue(line: String, tag: String): String = Regex("""$tag="([^"]*)"""").find(line)?.groupValues?.get(1).orEmpty()

    private suspend fun loadXtream(): List<Entry> {
        if (server().isBlank() || user().isBlank() || pass().isBlank()) return emptyList()
        val out = ArrayList<Entry>()
        if (showLive()) out += xtreamArray("get_live_streams", Kind.LIVE, "stream_id", "name", "stream_icon")
        if (showVod()) out += xtreamArray("get_vod_streams", Kind.VOD, "stream_id", "name", "stream_icon")
        if (showSeries()) out += xtreamArray("get_series", Kind.SERIES, "series_id", "name", "cover")
        return out
    }

    private suspend fun xtreamArray(
        action: String,
        kind: Kind,
        idKey: String,
        nameKey: String,
        coverKey: String,
    ): List<Entry> {
        val array = api(action) as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.str(idKey)
            if (id.isBlank()) return@mapNotNull null
            Entry(
                token = "${kind.prefix}:$id",
                id = id,
                kind = kind,
                title = obj.str(nameKey).ifBlank { id },
                cover = obj.str(coverKey),
                group = kindLabel(kind),
                summary = obj.str("plot"),
                directUrl = "",
                extension = obj.str("container_extension"),
                added = obj.str("added").toLongOrNull() ?: 0L,
            )
        }
    }

    private suspend fun api(action: String): JsonElement {
        val url = "${server().trimEnd('/')}/player_api.php" +
            "?username=${encode(user())}&password=${encode(pass())}&action=$action"
        val body = client.newCall(GET(url, headers)).awaitSuccess().use { it.bodyString() }
        return runCatching { Json.parseToJsonElement(body) }.getOrDefault(JsonNull)
    }

    private fun kindLabel(kind: Kind): String = when (kind) {
        Kind.LIVE -> "Ao vivo"
        Kind.VOD -> "Filmes"
        Kind.SERIES -> "Séries"
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    // endregion

    // region catalog

    override suspend fun getPopularAnime(page: Int): AnimesPage = loadPlaylist().toPage(page)

    override suspend fun getLatestUpdates(page: Int): AnimesPage {
        val entries = loadPlaylist()
        val sorted = if (entries.any { it.added > 0 }) entries.sortedByDescending { it.added } else entries.asReversed()
        return sorted.toPage(page)
    }

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        val needle = query.trim()
        if (needle.isBlank()) return AnimesPage(emptyList(), false)
        return loadPlaylist().filter { it.title.contains(needle, ignoreCase = true) }.toPage(page)
    }

    private fun List<Entry>.toPage(page: Int): AnimesPage {
        val start = (page - 1).coerceAtLeast(0) * PAGE_SIZE
        if (start >= size) return AnimesPage(emptyList(), false)
        val items = drop(start).take(PAGE_SIZE)
        return AnimesPage(items.map { it.toSAnime() }, start + items.size < size)
    }

    private fun Entry.toSAnime(): SAnime = SAnime.create().apply {
        url = token
        title = this@toSAnime.title
        thumbnail_url = cover
        genre = group
    }

    override suspend fun getAnimeDetails(anime: SAnime): SAnime {
        val entry = findEntry(anime.url) ?: return anime
        return SAnime.create().apply {
            url = anime.url
            title = entry.title
            thumbnail_url = entry.cover
            description = entry.summary
            genre = entry.group
            status = SAnime.UNKNOWN
        }
    }

    private suspend fun findEntry(token: String): Entry? {
        if (token.isBlank()) return null
        return loadPlaylist().firstOrNull { it.token == token }
    }

    // endregion

    // region episodes, hosters and videos

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> {
        val entry = findEntry(anime.url) ?: return emptyList()
        if (entry.kind == Kind.SERIES) return seriesEpisodes(entry)

        return listOf(
            SEpisode.create().apply {
                url = streamUrl(entry, entry.id, entry.extension)
                name = entry.title
                episode_number = 1f
                scanlator = "HypeTv"
            },
        )
    }

    private suspend fun seriesEpisodes(entry: Entry): List<SEpisode> {
        val root = api("get_series_info&series_id=${entry.id}") as? JsonObject ?: return emptyList()
        val seasons = root["episodes"] as? JsonObject ?: return emptyList()
        val ordered = ArrayList<Triple<Int, Float, SEpisode>>()

        for ((season, value) in seasons) {
            val array = value as? JsonArray ?: continue
            val seasonNumber = season.toIntOrNull() ?: 0
            for (element in array) {
                val obj = element as? JsonObject ?: continue
                val id = obj.str("id")
                if (id.isBlank()) continue
                val number = obj.str("episode_num").toFloatOrNull() ?: 0f
                val title = obj.str("title").ifBlank { "Episódio ${number.toInt()}" }
                val ext = obj.str("container_extension").ifBlank { "mp4" }
                val episode = SEpisode.create().apply {
                    url = streamUrl(entry, id, ext)
                    name = if (seasonNumber > 0) "T$seasonNumber • $title" else title
                    episode_number = number
                    scanlator = "HypeTv"
                }
                ordered += Triple(seasonNumber, number, episode)
            }
        }

        return ordered.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
    }

    private fun streamUrl(entry: Entry, id: String, extension: String): String {
        if (entry.directUrl.isNotBlank()) return entry.directUrl
        val base = server().trimEnd('/')
        val credentials = "${user()}/${pass()}"
        return when (entry.kind) {
            Kind.LIVE -> "$base/live/$credentials/$id.${extension.ifBlank { "ts" }}"
            Kind.VOD -> "$base/movie/$credentials/$id.${extension.ifBlank { "mp4" }}"
            Kind.SERIES -> "$base/series/$credentials/$id.${extension.ifBlank { "mp4" }}"
        }
    }

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> = listOf(Hoster(hosterUrl = episode.url, hosterName = episode.name))

    override suspend fun getVideoList(hoster: Hoster): List<Video> {
        val url = hoster.hosterUrl
        if (url.isBlank()) return emptyList()
        return listOf(
            Video(
                videoUrl = url,
                videoTitle = if (url.contains(".m3u8")) "HLS" else "Auto",
                headers = headers,
            ),
        )
    }

    // endregion

    // region preferences

    private fun setting(key: String, fallback: String = ""): String = prefs.getString(key, fallback) ?: fallback

    private fun mode() = setting(PREF_MODE, MODE_M3U)
    private fun m3uUrl() = setting(PREF_M3U_URL).trim()
    private fun server() = setting(PREF_SERVER).trim()
    private fun user() = setting(PREF_USER).trim()
    private fun pass() = setting(PREF_PASS).trim()
    private fun showLive() = prefs.getBoolean(PREF_LIVE, true)
    private fun showVod() = prefs.getBoolean(PREF_VOD, true)
    private fun showSeries() = prefs.getBoolean(PREF_SERIES, true)

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        ListPreference(screen.context).apply {
            key = PREF_MODE
            title = "Tipo de lista"
            entries = arrayOf("Link M3U / M3U8", "Xtream Codes (servidor, usuário, senha)")
            entryValues = arrayOf(MODE_M3U, MODE_XTREAM)
            setDefaultValue(MODE_M3U)
            summary = "%s"
        }.also(screen::addPreference)

        editPreference(screen, PREF_M3U_URL, "Link da lista M3U", "Cole o endereço .m3u/.m3u8/.txt da sua lista")
        editPreference(screen, PREF_SERVER, "Xtream — servidor (DNS)", "Ex.: http://servidor:8080")
        editPreference(screen, PREF_USER, "Xtream — usuário")
        editPreference(screen, PREF_PASS, "Xtream — senha", masked = true)

        checkboxPreference(screen, PREF_LIVE, "Incluir canais ao vivo", true)
        checkboxPreference(screen, PREF_VOD, "Incluir filmes", true)
        checkboxPreference(screen, PREF_SERIES, "Incluir séries", true)
    }

    private fun editPreference(
        screen: PreferenceScreen,
        key: String,
        title: String,
        hint: String? = null,
        masked: Boolean = false,
    ) {
        EditTextPreference(screen.context).apply {
            this.key = key
            this.title = title
            setDefaultValue("")
            summary = describe(key, hint, masked)
            if (masked) {
                setOnBindEditTextListener { editText ->
                    editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
            }
            setOnPreferenceChangeListener { _, newValue ->
                val value = newValue as String
                prefs.edit().putString(key, value).apply()
                summary = describe(key, hint, masked)
                true
            }
        }.also(screen::addPreference)
    }

    // The password never goes back into the preference summary.
    private fun describe(key: String, hint: String?, masked: Boolean): String {
        val stored = setting(key)
        if (stored.isBlank()) return hint ?: "Não definido"
        return if (masked) "•••••• (definida)" else stored
    }

    private fun checkboxPreference(screen: PreferenceScreen, key: String, title: String, default: Boolean) {
        androidx.preference.CheckBoxPreference(screen.context).apply {
            this.key = key
            this.title = title
            setDefaultValue(default)
            setOnPreferenceChangeListener { _, newValue ->
                prefs.edit().putBoolean(key, newValue as Boolean).apply()
                true
            }
        }.also(screen::addPreference)
    }

    // endregion

    // region unused parser contract (the source talks to the playlist API directly)
    override fun popularAnimeRequest(page: Int): Request = throw UnsupportedOperationException()
    override fun popularAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException()
    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request = throw UnsupportedOperationException()
    override fun searchAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException()
    override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException()
    override fun latestUpdatesParse(response: Response): AnimesPage = throw UnsupportedOperationException()
    override fun animeDetailsParse(response: Response): SAnime = throw UnsupportedOperationException()
    override fun episodeListParse(response: Response): List<SEpisode> = throw UnsupportedOperationException()
    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()
    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()
    // endregion

    companion object {
        private const val MODE_M3U = "m3u"
        private const val MODE_XTREAM = "xtream"

        private const val PREF_MODE = "pref_mode"
        private const val PREF_M3U_URL = "pref_m3u_url"
        private const val PREF_SERVER = "pref_server"
        private const val PREF_USER = "pref_user"
        private const val PREF_PASS = "pref_pass"
        private const val PREF_LIVE = "pref_live"
        private const val PREF_VOD = "pref_vod"
        private const val PREF_SERIES = "pref_series"

        private const val PAGE_SIZE = 30
        private const val CACHE_TTL_MS = 10 * 60 * 1000L
    }
}

private fun JsonObject.str(key: String): String {
    val value = this[key] ?: return ""
    if (value is JsonNull) return ""
    return (value as? JsonPrimitive)?.content.orEmpty()
}
