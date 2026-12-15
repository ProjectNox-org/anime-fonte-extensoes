package eu.kanade.tachiyomi.animeextension.pt.atlasanime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AtlasAnimeParserTest {

    private val malBase = "https://cdn.myanimelist.net/images/anime/"

    @Test
    fun parseHomeSelectsPopularAndLatestWithCoverFallback() {
        val body = """
            {"sections":[
              {"key":"new-episodes","items":[
                {"id":"59415","title":"Assistir DARK MACHINE: The Animation Online","poster":"https://image.tmdb.org/t/p/w342/a.jpg"},
                {"id":"59415","title":"Duplicado","poster":"https://image.tmdb.org/t/p/w342/dup.jpg"},
                {"id":"59416","title":"Sem Poster","art":"123/456"}
              ]},
              {"key":"most-liked","items":[
                {"id":"64340","title":"Overgeared","poster":"https://image.tmdb.org/t/p/w342/over.jpg"},
                {"id":"64341","title":"Fallback Cover","art":"9/99"},
                {"id":"64340","title":"Duplicado","poster":"https://image.tmdb.org/t/p/w342/dup.jpg"}
              ]},
              {"key":"top-10","items":[
                {"id":"1","title":"Top 10","poster":"https://image.tmdb.org/t/p/w342/t.jpg"}
              ]}
            ]}
        """.trimIndent()

        val home = AtlasAnimeParser.parseHome(body)
        assertEquals(listOf("Overgeared", "Fallback Cover"), home.popular.map { it.title })
        assertEquals("https://image.tmdb.org/t/p/w342/over.jpg", home.popular[0].thumbnail)
        assertEquals("${malBase}9/99l.jpg", home.popular[1].thumbnail)
        assertEquals(listOf("DARK MACHINE: The Animation", "Sem Poster"), home.latest.map { it.title })
        assertEquals("${malBase}123/456l.jpg", home.latest[1].thumbnail)

        val fallback = AtlasAnimeParser.parseHome(
            """{"sections":[{"key":"top-10","items":[{"id":"7","title":"Top","poster":"https://img/t.jpg"}]}]}""",
        )
        assertEquals(listOf("Top"), fallback.popular.map { it.title })
        assertTrue(fallback.latest.isEmpty())
    }

    @Test
    fun parseSearchFiltersBrokenIdsAndPaginates() {
        val body = """
            {"total":110,"items":[
              {"id":21,"title":"One Piece","art":"1244/138851","poster":""},
              {"id":"5","title":"Poster Only","poster":"https://img/p.jpg"},
              {"id":"cineflix-123","title":"Cineflix","art":"1/2"},
              {"id":"invalid","title":"Invalid","art":"1/2"},
              {"id":21,"title":"Duplicate","art":"1244/138851"}
            ]}
        """.trimIndent()

        val page1 = AtlasAnimeParser.parseSearch(body, 1)
        assertEquals(listOf("One Piece", "Poster Only"), page1.items.map { it.title })
        assertEquals("${malBase}1244/138851l.jpg", page1.items[0].thumbnail)
        assertEquals("https://img/p.jpg", page1.items[1].thumbnail)
        assertTrue(page1.hasNextPage)
        assertFalse(AtlasAnimeParser.parseSearch(body, 3).hasNextPage)
        assertFalse(AtlasAnimeParser.parseSearch("""{"total":40,"items":[]}""", 1).hasNextPage)
    }

    @Test
    fun parseDetailReadsEntryAndFicha() {
        val html = """
            <html>
            <head><meta property="og:image" content="${malBase}000/1l.jpg"></head>
            <body>
              <h1>Fallback Title</h1>
              <script type="application/json" id="public-title-entry">
                {"id":"animefire-abc123","title":"One Piece","year":1999,
                 "genres":["Ação","Aventura"],"art":"1244/138851","format":"Filme"}
              </script>
              <div id="atlas-resumo">Sinopse de teste.</div>
              <section id="atlas-ficha"><p>Filme · 100 min · Toei Animation</p></section>
            </body>
            </html>
        """.trimIndent()

        val detail = AtlasAnimeParser.parseDetail(html, "/anime/one-piece")
        assertEquals("animefire-abc123", detail.internalId)
        assertEquals("One Piece", detail.title)
        assertEquals("Filme", detail.format)
        assertEquals("${malBase}1244/138851l.jpg", detail.thumbnail)
        assertEquals("Ação, Aventura", detail.genres)
        assertEquals("Toei Animation", detail.author)
        assertTrue(detail.description.contains("Sinopse de teste."))
        assertTrue(detail.description.contains("Ano: 1999"))
        assertTrue(detail.description.contains("Formato: Filme"))
        assertTrue(detail.description.contains("Estúdio: Toei Animation"))
        assertFalse(detail.description.contains("Status: Não informado pelo site"))
    }

    @Test
    fun parseEpisodesSortsAndFallsBackForMovies() {
        val body = """
            {"episodes":{"10":"Dublado & Legendado","2":"Legendado","1":"Dublado","filme":"Legendado","extra":"Dublado"}}
        """.trimIndent()

        val episodes = AtlasAnimeParser.parseEpisodes(body, "21")
        assertEquals(listOf("Episódio 10", "Episódio 2", "Episódio 1", "Episódio extra", "Filme"), episodes.map { it.name })
        assertEquals(listOf(10f, 2f, 1f, 1f, 1f), episodes.map { it.episodeNumber })
        assertEquals(listOf("Dublado & Legendado", "Legendado", "Dublado", "Dublado", "Legendado"), episodes.map { it.scanlator })
        assertEquals(listOf("10", "2", "1", "extra", "filme"), episodes.map { it.key })

        val empty = AtlasAnimeParser.parseEpisodes("""{"episodes":{}}""", "12001", isMovie = true)
        assertEquals(1, empty.size)
        assertEquals("Filme", empty[0].name)
        assertEquals("filme", empty[0].key)
        assertEquals(1f, empty[0].episodeNumber)
        assertTrue(AtlasAnimeParser.parseEpisodes("""{"episodes":{}}""", "12001", isMovie = false).isEmpty())
    }

    @Test
    fun parseSourcesResolvesHlsAndSkipsEmbeds() {
        val body = """
            {"sources":[
              {"kind":"hls","src":"/api/animefire-hls/abc","edition":"dub-br","label":"AnimeFire","machineTranslated":false},
              {"kind":"hls","src":"/api/animefire-hls/abc","edition":"dub-br","label":"Duplicate"},
              {"kind":"hls","src":"https://cdn.example/master.m3u8","edition":"sub-pt","label":"Custom","machineTranslated":true},
              {"kind":"hls","src":"/api/animefire-hls/def","edition":"original","label":"AnimeFire"},
              {"kind":"embed","src":"https://shonen.to/embed/anilist/1/1","edition":"original","label":"Shonen"}
            ]}
        """.trimIndent()

        val apiBase = "https://player.atlasanime.com.br"
        val sources = AtlasAnimeParser.parseSources(body, apiBase)
        assertEquals(3, sources.size)
        assertEquals("https://player.atlasanime.com.br/api/animefire-hls/abc", sources[0].url)
        assertEquals("AnimeFire - Dublado", sources[0].title)
        assertEquals("https://cdn.example/master.m3u8", sources[1].url)
        assertEquals("Custom - Legendado (PT) (Tradução automática)", sources[1].title)
        assertEquals("AnimeFire - Original", sources[2].title)
        assertTrue(sources.none { it.url.contains("shonen.to") })
    }

    @Test
    fun selectAvcVariantPrefersCompatibleH264() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1529031,RESOLUTION=854x480,CODECS="av01.0.04M.08,mp4a.40.2"
            /api/animefire-hls/av1-480
            #EXT-X-STREAM-INF:BANDWIDTH=4214280,RESOLUTION=1280x720,CODECS="avc1.64001f,mp4a.40.2"
            /api/animefire-hls/avc-720
        """.trimIndent()

        val selected = AtlasAnimeParser.selectAvcVariant(
            master,
            "https://player.atlasanime.com.br/api/animefire-hls/master",
        )
        assertEquals("https://player.atlasanime.com.br/api/animefire-hls/avc-720", selected)
        assertEquals(null, AtlasAnimeParser.selectAvcVariant("#EXTM3U", "https://player.atlasanime.com.br/master.m3u8"))
    }
}
