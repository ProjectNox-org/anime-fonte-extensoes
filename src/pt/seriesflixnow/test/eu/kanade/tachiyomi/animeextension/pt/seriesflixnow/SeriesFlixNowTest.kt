package eu.kanade.tachiyomi.animeextension.pt.seriesflixnow

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Test

class SeriesFlixNowTest {

    @Test
    fun testSeriesDetailsParsing() {
        val doc = Jsoup.parse(
            """
            <div class="filme-meta">
                <h1>Dexter – Assistir Online Grátis em HD (Série Completa)</h1>
                <p class="info-item">Categorias: <a href="/genero/drama">Drama</a> <a href="/genero/suspense">Suspense</a></p>
            </div>
            <section class="seo-content"><p>Um analista forense de Miami.</p></section>
            """.trimIndent(),
        )

        assertEquals("Dexter", SeriesFlixParser.title(doc))
        assertEquals("Drama, Suspense", SeriesFlixParser.genres(doc))
        assertEquals(
            "Um analista forense de Miami.",
            SeriesFlixParser.synopsis(
                Jsoup.parse("<div class=\"sinopse\">Um analista forense de Miami.</div>"),
            ),
        )
    }

    @Test
    fun testMovieDetailsParsing() {
        val doc = Jsoup.parse(
            """
            <div class="filme-meta">
                <h1>Assistir Love (2015) Online Dublado e Legendado</h1>
                <p>Categorias: <a href="/genero/drama">Drama</a> <a href="/genero/romance">Romance</a></p>
            </div>
            <section class="filme-informacoes">
                <p><strong>Sinopse:</strong> Uma história de amor em Paris.</p>
            </section>
            """.trimIndent(),
        )

        assertEquals("Love (2015)", SeriesFlixParser.title(doc))
        assertEquals("Drama, Romance", SeriesFlixParser.genres(doc))
        assertEquals("Uma história de amor em Paris.", SeriesFlixParser.synopsis(doc))
    }

    @Test
    fun testPlenoPlayerTokenExtraction() {
        val tvHtml = "<script>var TVSHOW_TOKEN = '1797452425.abc123'; var DIRECT_EPISODE_ID = 1;</script>"
        val movieHtml = "url: `/api`, data: { action : 'getPlayer', video_id, player_token: '1797452449.def456' }"

        assertEquals("1797452425.abc123", SeriesFlixParser.playerToken(tvHtml))
        assertEquals("1797452449.def456", SeriesFlixParser.playerToken(movieHtml))
    }

    @Test
    fun testPlenoPlayerIdsParsing() {
        val optionsJson = """
            {"data":{"options":[{"ID":"dyn:episode:53241:vaiquecol"},{"ID":1065984}]}}
        """.trimIndent()
        assertEquals(
            listOf("dyn:episode:53241:vaiquecol", "1065984"),
            SeriesFlixParser.episodePlayerIds(optionsJson),
        )

        val movieHtml = """
            <script>
              const template = `<div class="player_select_item" data-id="${'$'}{player['ID']}"></div>`;
            </script>
            <div class="player_select_item" data-id="dyn:movie:15579:vaiquecol"></div>
            <div class="player_select_item" data-id="dyn:movie:15579:superflix"></div>
        """.trimIndent()
        assertEquals(
            listOf("dyn:movie:15579:vaiquecol", "dyn:movie:15579:superflix"),
            SeriesFlixParser.moviePlayerIds(movieHtml),
        )
    }
}
