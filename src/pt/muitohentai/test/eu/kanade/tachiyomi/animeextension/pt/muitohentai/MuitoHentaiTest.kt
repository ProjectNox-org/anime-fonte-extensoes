package eu.kanade.tachiyomi.animeextension.pt.muitohentai

import okhttp3.Headers
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MuitoHentaiTest {

    @Test
    fun `extractHosters prioritizes P2 over HD and handles relative single-quoted iframes`() {
        val html = """
            <div class="playex">
              <div id="option-0"><iframe src='https://www.hentaitube.online/players_sites/mt/hd.php?idplay=abc'></iframe></div>
              <div id="option-1"><iframe src='/players/p2/?padrao=xyz'></iframe></div>
            </div>
        """.trimIndent()
        val hosters = MuitoHentai.extractHosters(Jsoup.parse(html), "https://www.muitohentai.com")
        assertEquals(listOf("P2", "HD"), hosters.map { it.hosterName })
        assertEquals("https://www.muitohentai.com/players/p2/?padrao=xyz", hosters[0].hosterUrl)
        assertEquals("https://www.hentaitube.online/players_sites/mt/hd.php?idplay=abc", hosters[1].hosterUrl)
    }

    @Test
    fun `extractSourceUrls skips pre-roll ads and resolves relative urls`() {
        val html = """
            <video>
              <source src="https://server4.baixarhentais.com/lote1/pre-roll/game2.mp4" type="video/mp4">
              <source src="/players/p2/p2.php?id=abc" type="video/mp4">
            </video>
        """.trimIndent()
        val urls = MuitoHentai.extractSourceUrls(
            Jsoup.parse(html),
            "https://www.muitohentai.com/players/p2/?padrao=abc",
        )
        assertEquals(listOf("https://www.muitohentai.com/players/p2/p2.php?id=abc"), urls)
    }

    @Test
    fun `extractBloggerVideos unescapes html and unicode entities`() {
        val html = """
            <script>
            var cfg = {&quot;streams&quot;:[{&quot;play_url&quot;:&quot;https:\/\/rr1.googlevideo.com\/videoplayback?id\u003d1\u0026itag\u003d18&quot;,&quot;format_id&quot;:18},{&quot;play_url&quot;:&quot;https:\/\/rr1.googlevideo.com\/videoplayback?id\u003d2\u0026itag\u003d22&quot;,&quot;format_id&quot;:22}]};
            </script>
        """.trimIndent()
        val videos = MuitoHentai.extractBloggerVideos(html, Headers.headersOf("Referer", "https://www.muitohentai.com/"))
        assertEquals(2, videos.size)
        assertEquals("Blogger 720p", videos[0].videoTitle)
        assertTrue(videos[0].videoUrl.contains("id=2&itag=22"))
        assertEquals("Blogger 360p", videos[1].videoTitle)
        assertTrue(videos[1].videoUrl.contains("id=1&itag=18"))
    }

    @Test
    fun `parseSeriesCard extracts official poster and info url from hentai listing`() {
        val html = """
            <div id="archive-content">
              <article class="item tvshows">
                <div class="poster">
                  <img src="https://www.muitohentai.com/cdn/uploads/928c9e45ca9cecde71e5c5a2a2a72616.jpeg" alt="Ochiru Part Tsuma">
                  <a href="/info/ochiru-part-tsuma/"><div class="see"></div></a>
                </div>
                <div class="data"><h3><a href="/info/ochiru-part-tsuma/">Ochiru Part Tsuma</a></h3></div>
              </article>
            </div>
        """.trimIndent()
        val el = Jsoup.parse(html, "https://www.muitohentai.com/hentai/").selectFirst("article.item.tvshows")!!
        val anime = MuitoHentai.parseSeriesCard(el, "https://www.muitohentai.com")
        assertEquals("/info/ochiru-part-tsuma/", anime.url)
        assertEquals("Ochiru Part Tsuma", anime.title)
        assertEquals("https://www.muitohentai.com/cdn/uploads/928c9e45ca9cecde71e5c5a2a2a72616.jpeg", anime.thumbnailUrl)
    }

    @Test
    fun `extractDetailsPoster prefers sheader poster and og image over episode thumbnails`() {
        val htmlWithPoster = """
            <html><head><meta property="og:image" content="https://www.muitohentai.com/cdn/uploads/og.jpeg"></head>
            <body>
              <div class="sheader"><div class="poster"><img src="https://www.muitohentai.com/cdn/uploads/official.jpeg"></div></div>
              <article class="item"><div class="poster"><img src="https://www.muitohentai.com/cdn/uploads/ep-frame.jpeg"></div></article>
            </body></html>
        """.trimIndent()
        assertEquals(
            "https://www.muitohentai.com/cdn/uploads/official.jpeg",
            MuitoHentai.extractDetailsPoster(Jsoup.parse(htmlWithPoster), "https://www.muitohentai.com"),
        )

        val htmlOnlyEpisode = """
            <html><body>
              <article class="item"><div class="poster"><img src="https://www.muitohentai.com/cdn/uploads/ep-frame.jpeg"></div></article>
            </body></html>
        """.trimIndent()
        assertEquals(
            null,
            MuitoHentai.extractDetailsPoster(Jsoup.parse(htmlOnlyEpisode), "https://www.muitohentai.com"),
        )
    }
}
