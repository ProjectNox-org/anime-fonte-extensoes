package eu.kanade.tachiyomi.animeextension.en.hentaihaven

import eu.kanade.tachiyomi.animeextension.en.hentaihaven.extractors.OctopusExtractor
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HentaiHavenTest {

    private val masterUrl = "https://octopusmanifest.org/91ebdbf1-156f-4f2c-be81-a27d151d9fa8/playlist_vp9.m3u8".toHttpUrl()

    private val samplePlaylist = """
        #EXTM3U
        #EXT-X-VERSION:7
        #EXT-X-MEDIA:URI="snd/a.m3u8",TYPE=AUDIO,GROUP-ID="audio",LANGUAGE="en",NAME="English",DEFAULT=YES,AUTOSELECT=YES
        #EXT-X-MEDIA:URI="s/ar.vtt",TYPE=SUBTITLES,GROUP-ID="subs",LANGUAGE="ar",NAME="Ar",DEFAULT=NO,AUTOSELECT=NO,FORCED=NO
        #EXT-X-MEDIA:URI="s/de.vtt",TYPE=SUBTITLES,GROUP-ID="subs",LANGUAGE="de",NAME="German",DEFAULT=NO,AUTOSELECT=NO,FORCED=NO
        #EXT-X-MEDIA:URI="s/en.vtt",TYPE=SUBTITLES,GROUP-ID="subs",LANGUAGE="en",NAME="English",DEFAULT=YES,AUTOSELECT=YES,FORCED=NO
        #EXT-X-MEDIA:URI="s/es.vtt",TYPE=SUBTITLES,GROUP-ID="subs",LANGUAGE="es",NAME="Spanish",DEFAULT=NO,AUTOSELECT=NO,FORCED=NO
        #EXT-X-MEDIA:URI="s/fr.vtt",TYPE=SUBTITLES,GROUP-ID="subs",LANGUAGE="fr",NAME="French",DEFAULT=NO,AUTOSELECT=NO,FORCED=NO
        #EXT-X-MEDIA:URI="s/pt.vtt",TYPE=SUBTITLES,GROUP-ID="subs",LANGUAGE="pt",NAME="Portuguese",DEFAULT=NO,AUTOSELECT=NO,FORCED=NO
        #EXT-X-MEDIA:URI="s/ru.vtt",TYPE=SUBTITLES,GROUP-ID="subs",LANGUAGE="ru",NAME="Russian",DEFAULT=NO,AUTOSELECT=NO,FORCED=NO
        #EXT-X-STREAM-INF:BANDWIDTH=2905000,RESOLUTION=1920x1080,CODECS="vp09.00.41.08.00.01.01.01.00,mp4a.40.2",AUDIO="audio",SUBTITLES="subs"
        vp_io8op/v.m3u8
    """.trimIndent().lines()

    @Test
    fun `apiLocaleFor maps all supported site locales and pt-BR alias`() {
        assertEquals("pt", HentaiHaven.apiLocaleFor("pt-BR"))
        assertEquals("pt", HentaiHaven.apiLocaleFor("pt"))
        assertEquals("es", HentaiHaven.apiLocaleFor("es"))
        assertEquals("de", HentaiHaven.apiLocaleFor("de"))
        assertEquals("ru", HentaiHaven.apiLocaleFor("ru"))
        assertEquals("en", HentaiHaven.apiLocaleFor("en"))
    }

    @Test
    fun `localizedPath normalizes prefixes without duplicating locale segments`() {
        assertEquals("/watch/sample/", HentaiHaven.localizedPath("/watch/sample/", "en"))
        assertEquals("/watch/sample/", HentaiHaven.localizedPath("/pt/watch/sample/episode-1/", "en"))
        assertEquals("/pt/watch/sample/", HentaiHaven.localizedPath("/watch/sample/", "pt"))
        assertEquals("/pt/watch/sample/", HentaiHaven.localizedPath("/pt/watch/sample/", "pt"))
        assertEquals("/es/watch/sample/", HentaiHaven.localizedPath("/watch/sample/", "es"))
        assertEquals("/de/watch/sample/", HentaiHaven.localizedPath("/es/watch/sample/", "de"))
        assertEquals("/ru/watch/sample/", HentaiHaven.localizedPath("/watch/sample/", "ru"))
    }

    @Test
    fun `parseSubtitleTracks puts Portuguese first for pt preference and keeps English`() {
        val tracks = OctopusExtractor.parseSubtitleTracks(masterUrl, samplePlaylist, "pt-BR")
        assertEquals(7, tracks.size)
        assertEquals("Português", tracks[0].lang)
        assertTrue(tracks[0].url.endsWith("/s/pt.vtt"))
        assertEquals("English", tracks[1].lang)
        assertTrue(tracks[1].url.endsWith("/s/en.vtt"))
    }

    @Test
    fun `parseSubtitleTracks puts English first for en preference and keeps Portuguese`() {
        val tracks = OctopusExtractor.parseSubtitleTracks(masterUrl, samplePlaylist, "en")
        assertEquals(7, tracks.size)
        assertEquals("English", tracks[0].lang)
        assertTrue(tracks[0].url.endsWith("/s/en.vtt"))
        assertEquals("Português", tracks[1].lang)
        assertTrue(tracks[1].url.endsWith("/s/pt.vtt"))
    }

    @Test
    fun `parseSubtitleTracks puts Spanish, German, and Russian first for respective locales`() {
        val es = OctopusExtractor.parseSubtitleTracks(masterUrl, samplePlaylist, "es")
        assertEquals("Español", es[0].lang)
        assertTrue(es[0].url.endsWith("/s/es.vtt"))

        val de = OctopusExtractor.parseSubtitleTracks(masterUrl, samplePlaylist, "de")
        assertEquals("Deutsch", de[0].lang)
        assertTrue(de[0].url.endsWith("/s/de.vtt"))

        val ru = OctopusExtractor.parseSubtitleTracks(masterUrl, samplePlaylist, "ru")
        assertEquals("Русский", ru[0].lang)
        assertTrue(ru[0].url.endsWith("/s/ru.vtt"))
    }

    @Test
    fun `parseSubtitleTracks falls back to English vtt when playlist has no subtitle media tags`() {
        val tracks = OctopusExtractor.parseSubtitleTracks(masterUrl, listOf("#EXTM3U", "#EXT-X-VERSION:7"), "pt")
        assertEquals(1, tracks.size)
        assertEquals("English", tracks[0].lang)
        assertTrue(tracks[0].url.endsWith("/s/en.vtt"))
    }
}
