package eu.kanade.tachiyomi.animeextension.pt.anitsu

import keiyoushi.utils.parseAs
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.SocketTimeoutException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton

class AnitsuTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun setup() {
            Injekt.addSingleton(Json { ignoreUnknownKeys = true })
        }
    }

    @Test
    fun catalog() {
        val catalog = """{"total": 4, "animes": [{"id": 28633, "name": "Naruto Shippuuden", "path": "Animes/Letra N", "jikan": "{\"title\": \"Naruto: Shippuuden\", \"images\": {\"jpg\": {\"image_url\": \"https://cdn.myanimelist.net/images/anime/1565/111305.jpg\", \"small_image_url\": \"https://cdn.myanimelist.net/images/anime/1565/111305t.jpg\", \"large_image_url\": \"https://cdn.myanimelist.net/images/anime/1565/111305l.jpg\"}, \"webp\": {\"image_url\": \"https://cdn.myanimelist.net/images/anime/1565/111305.webp\", \"small_image_url\": \"https://cdn.myanimelist.net/images/anime/1565/111305t.webp\", \"large_image_url\": \"https://cdn.myanimelist.net/images/anime/1565/111305l.webp\"}}, \"status\": \"Finished Airing\"}", "hidden": 0, "media_type": "anime"}]}""".parseAs<Catalog>()
        val item = catalog.visible().single()
        assertEquals("Animes/Letra N/Naruto Shippuuden", item.folder)
        assertTrue(item.metadata()?.cover?.startsWith("https://cdn.myanimelist.net/") == true)
        assertEquals("naruto & +", catalogUrl(2, "naruto & +").queryParameter("q"))
        assertTrue(catalog.hasNext(1, 3))
        assertTrue(!catalog.hasNext(2, 3))
    }

    @Test
    fun folders() {
        assertEquals(listOf("10.mkv", "2.MP4"), listOf("2.MP4", "10.mkv", "3.ass").filter(::isVideo).sortedByDescending(::naturalKey))
        assertEquals("Animes/A + #1", cloudUrl("https://example.org/api/preview", "Animes/A + #1").queryParameter("path"))
    }

    @Test
    fun lockedAndEmpty() {
        assertTrue(locked(401) && locked(403) && !locked(429))
        assertTrue("""{"files":[]}""".parseAs<Directory>().files.isEmpty())
    }

    @Test
    fun playerUsesSessionOnlyForTheOriginalRequest() {
        val sent = okhttp3.Request.Builder().url("https://example.org/api/preview?path=video.mp4")
            .header("Range", "bytes=0-0").header("Cookie", "session=fake").build()
        val headers = playbackHeaders(sent, sent.url)!!
        assertEquals("session=fake", headers["Cookie"])
        assertEquals(null, headers["Range"])
        assertEquals(null, playbackHeaders(sent, sent.url.newBuilder().host("other.example.org").build()))
    }

    @Test
    fun modifiedTime() {
        assertEquals(1000L, fileTime("1970-01-01T00:00:01.000000+00:00"))
        assertEquals(0L, fileTime(null))
    }

    @Test
    fun filtersHiddenAndNonAnime() {
        val catalog = """{"total":2,"animes":[{"name":"A","path":"Animes/A","hidden":1,"media_type":"anime"},{"name":"B","path":"Doramas","hidden":0,"media_type":"dorama"}]}""".parseAs<Catalog>()
        assertTrue(catalog.visible().isEmpty())
    }

    @Test
    fun numbersAndSeasons() {
        assertEquals(2, seasonNumber("S02E10 [1080p]"))
        assertEquals(10f, episodeNumber("S02E10 [1080p]"))
        assertEquals(3f, episodeNumber("[Grupo] Obra - 03v2 [720p]"))
        assertEquals(1.5f, episodeNumber("Episódio 01.5"))
        assertEquals(3, seasonNumber("3ª Temporada/01"))
        assertEquals(null, episodeNumber("Filme (2023) [1080p]"))
        assertEquals(null, episodeNumber("NCOP 01"))
    }

    @Test
    fun embeddedAudio() {
        assertTrue(audioOptions("auto").isEmpty())
        assertEquals(listOf("alang" to "por,pt,pt-BR"), audioOptions("por"))
        assertEquals(listOf("aid" to "2"), audioOptions("2"))
        assertTrue(audioOptions("unknown").isEmpty())
    }

    @Test
    fun bleachExternalSubtitle() {
        val name = "Bleach.2018.1080p.NF.WEB-DL.DDP5.1.x264-PiA"
        val folder = "Animes/Letra B/Bleach/Bleach [Live Action]/$name"
        val path = "$folder/Legenda/$name.srt"
        val files = listOf(path, "$folder/Legenda/Outro.srt", "Outra edição/Legenda/$name.srt")
        val tracks = externalSubtitles("https://example.org/api/preview", "$folder/$name.mkv", files)
        assertEquals(listOf(cloudUrl("https://example.org/api/preview", path).toString() to "Externa (SRT)"), tracks)
        assertTrue(!isVideo(path))
    }

    @Test
    fun subtitlesBelongOnlyToTheSelectedVersion() {
        val root = "Versão + #1"
        val files = listOf(
            "$root/01.pt-BR.ass", "$root/Subs/01.en.SRT", "$root/01.srt", "$root/01.srt",
            "$root/02.srt", "$root/010.srt", "$root/01.5.srt", "$root/01.mkv",
            "$root/Outra/01.srt", "$root/Legendas/02/01.srt", "$root/01.mkv.srt",
        )
        val endpoint = "https://example.org/api/preview"
        val result = externalSubtitles(endpoint, "$root/01.mkv", files)
        assertEquals(files.take(3).map { cloudUrl(endpoint, it).toString() }, result.map { it.first })
        assertEquals(listOf("pt-BR (ASS)", "en (SRT)", "Externa (SRT)"), result.map { it.second })
        assertTrue(externalSubtitles(endpoint, "Outra versão/01.mkv", files).isEmpty())
        assertTrue(externalSubtitles(endpoint, "$root/01.mkv", emptyList()).isEmpty())
    }

    private fun response(code: Int, retryAfter: String? = null) = Response.Builder()
        .request(Request.Builder().url("https://example.org/api/files").build())
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("test")
        .apply { if (retryAfter != null) header("Retry-After", retryAfter) }
        .body("""{"files":[]}""".toResponseBody())
        .build()

    @Test
    fun temporaryFailureRetriesOnlyTheAffectedFolder() = runBlocking {
        val calls = mutableListOf<Int>()
        val waits = mutableListOf<Long>()
        for (folder in 1..48) {
            val result = listingRequest({ waits.add(it) }) {
                calls.add(folder)
                if (folder == 17 && calls.count { it == folder } == 1) response(429, "7") else response(200)
            }
            result.use { assertEquals(200, it.code) }
        }
        assertEquals((1..17).toList() + (17..48).toList(), calls)
        assertEquals(listOf(7000L), waits)
    }

    @Test
    fun transientListingFailuresHaveABudget() = runBlocking {
        val waits = mutableListOf<Long>()
        var calls = 0
        val result = listingRequest({ waits.add(it) }) {
            calls++
            if (calls == 1) throw SocketTimeoutException()
            response(502)
        }
        result.use { assertEquals(502, it.code) }
        assertEquals(3, calls)
        assertEquals(listOf(2000L, 5000L), waits)
    }

    @Test
    fun lockedMissingAndLongWaitsAreNotRetried() = runBlocking {
        for (code in listOf(401, 403, 404, 429)) {
            var calls = 0
            val result = listingRequest({ throw AssertionError() }) {
                calls++
                response(code, if (code == 429) "120" else null)
            }
            result.use { assertEquals(code, it.code) }
            assertEquals(1, calls)
        }
    }
}
