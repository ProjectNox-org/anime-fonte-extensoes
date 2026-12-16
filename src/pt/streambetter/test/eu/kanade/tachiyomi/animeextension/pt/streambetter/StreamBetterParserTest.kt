package eu.kanade.tachiyomi.animeextension.pt.streambetter

import eu.kanade.tachiyomi.animesource.model.SAnime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamBetterParserTest {
    @Test
    fun parseCatalogFiltersSeriesOverlapAndBuildsCoverUrl() {
        val body = """
            {
              "success": true,
              "titles": [
                {"id": 1, "tmdb_id": 10, "title": "Anime", "type": "tv", "poster_path": "https://image.tmdb.org/t/p/w500/a.jpg", "content_kind": "anime"},
                {"id": 2, "tmdb_id": 20, "title": "Serie", "type": "tv", "poster_path": "/b.jpg", "content_kind": null},
                {"id": 3, "tmdb_id": 30, "title": "Dorama", "type": "tv", "poster_path": "", "content_kind": "dorama"}
              ],
              "pagination": {"currentPage": 1, "totalPages": 3, "totalItems": 50, "limit": 24}
            }
        """.trimIndent()

        val page = StreamBetterParser.parseCatalog(body, StreamBetterKind.SERIES, 1)
        assertEquals(listOf(20), page.items.map { it.tmdbId })
        assertEquals("https://image.tmdb.org/t/p/w500/b.jpg", page.items.single().thumbnail)
        assertTrue(page.hasNextPage)

        val movies = StreamBetterParser.parseCatalog(body, StreamBetterKind.MOVIE, 1)
        assertEquals(
            listOf(
                "https://image.tmdb.org/t/p/w500/a.jpg",
                "https://image.tmdb.org/t/p/w500/b.jpg",
                "https://streambetter.me/apple-touch-icon.png",
            ),
            movies.items.map { it.thumbnail },
        )
    }

    @Test
    fun parseSearchClassifiesAndFiltersCatalogMembership() {
        val ids = StreamBetterParser.parseIds(
            """
            {"success": true, "ids": {"anime": [10], "dorama": [20], "movie": [30], "tv": [40]}}
            """.trimIndent(),
        )
        val body = """
            [
              {"id": 10, "title": "Anime", "media_type": "tv", "poster_path": "/a.jpg"},
              {"id": 20, "title": "Dorama", "media_type": "tv", "poster_path": "/b.jpg"},
              {"id": 30, "title": "Filme", "media_type": "movie", "poster_path": "/c.jpg"},
              {"id": 40, "title": "Serie", "media_type": "tv", "poster_path": "/d.jpg"},
              {"id": 999, "title": "Fora", "media_type": "movie", "poster_path": "/e.jpg"}
            ]
        """.trimIndent()

        val movies = StreamBetterParser.parseSearch(body, setOf(StreamBetterKind.MOVIE, StreamBetterKind.SERIES), ids)
        assertEquals(listOf(30, 40), movies.map { it.tmdbId })
        assertEquals(listOf(StreamBetterKind.MOVIE, StreamBetterKind.SERIES), movies.map { it.kind })
        assertEquals("https://image.tmdb.org/t/p/w500/c.jpg", movies.first().thumbnail)
    }

    @Test
    fun parseRecentsUsesCatalogIdsAndPagination() {
        val ids = StreamBetterIds(anime = setOf(10), dorama = setOf(20), movie = setOf(30), tv = setOf(40))
        val body = """
            {
              "success": true,
              "titles": [
                {"id": "local_1", "tmdb_id": 10, "title": "Anime Recente", "type": "tv", "poster_path": "https://image.tmdb.org/t/p/w500/a.jpg"},
                {"id": "local_2", "tmdb_id": 30, "title": "Filme Recente", "type": "movie", "poster_path": "https://image.tmdb.org/t/p/w500/b.jpg"}
              ],
              "pagination": {"currentPage": 2, "totalPages": 5, "totalItems": 100, "limit": 24}
            }
        """.trimIndent()
        val page = StreamBetterParser.parseRecents(body, setOf(StreamBetterKind.ANIME), ids)
        assertEquals(listOf(10), page.items.map { it.tmdbId })
        assertTrue(page.hasNextPage)
    }

    @Test
    fun parseDetailExtractsMetadataAndSeasons() {
        val html = """
            <html><head>
              <meta property="og:title" content="Naruto (2002) — assistir online — StreamBetter">
              <meta property="og:image" content="https://streambetter.me/api/tmdb-image/w500/poster.jpg">
            </head><body>
              <div class="titulo-info">
                <span class="badge tv">Série</span>
                <h1>Naruto</h1>
                <div class="info-chips">
                  <span class="info-chip"><span>2002</span></span>
                  <span class="info-chip"><span>4 temporadas</span></span>
                  <span class="info-chip"><span>Status: Encerrada</span></span>
                </div>
                <div class="genre-chips-group"><div class="genre-chips">
                  <span class="genre-chip">Animação</span><span class="genre-chip">Ação</span>
                </div></div>
                <p class="titulo-overview">Sinopse do Naruto.</p>
              </div>
              <div class="extra-details-list">
                <span class="extra-detail-label">Criado por</span><span class="extra-detail-value">Masashi Kishimoto</span>
                <span class="extra-detail-label">Produtoras</span><span class="extra-detail-value">Pierrot</span>
              </div>
              <details class="season-block" data-season="1"></details>
              <details class="season-block" data-season="4"></details>
            </body></html>
        """.trimIndent()
        val detail = StreamBetterParser.parseDetail(html, "/titulo/46260-naruto")
        assertEquals("Naruto", detail.title)
        assertEquals("https://streambetter.me/api/tmdb-image/w500/poster.jpg", detail.thumbnail)
        assertEquals("Animação, Ação", detail.genres)
        assertEquals("Sinopse do Naruto.", detail.description)
        assertEquals("Masashi Kishimoto", detail.author)
        assertEquals(SAnime.COMPLETED, detail.status)
        assertFalse(detail.isMovie)
        assertEquals(listOf(1, 4), detail.seasons)
        assertEquals(46260, detail.tmdbId)
    }

    @Test
    fun parseDetailHandlesMovie() {
        val html = """
            <html><head><meta property="og:image" content="https://x/poster.jpg"></head><body>
              <span class="badge movie">Filme</span><h1>Love</h1>
              <div class="info-chips"><span class="info-chip">Status: Lançado</span></div>
              <button class="watch-btn" data-watch="/filme/292431">Assistir</button>
            </body></html>
        """.trimIndent()
        val detail = StreamBetterParser.parseDetail(html, "/titulo/292431-love")
        assertTrue(detail.isMovie)
        assertEquals("/filme/292431", detail.watchUrl)
        assertEquals(SAnime.COMPLETED, detail.status)
        assertEquals(292431, detail.tmdbId)
    }

    @Test
    fun parseSeasonEpisodesExtractsWatchUrlAndTitle() {
        val html = """
            <html><body>
              <details class="season-block" open data-season="1">
                <ul class="episodes-list">
                  <li class="episode-row">
                    <div class="episode-details">
                      <div class="episode-heading"><span class="ep-number">EP 1</span><span class="ep-title">Piloto</span></div>
                      <div class="ep-air-date"><span class="detail-label">Lançou em:</span>03/10/2002</div>
                    </div>
                    <button class="watch-btn" data-watch="/serie/46260/1/1">Assistir</button>
                  </li>
                  <li class="episode-row">
                    <div class="episode-details">
                      <div class="episode-heading"><span class="ep-number">EP 2</span><span class="ep-title">Episódio 2</span></div>
                    </div>
                    <button class="watch-btn" data-watch="/serie/46260/1/2">Assistir</button>
                  </li>
                </ul>
              </details>
            </body></html>
        """.trimIndent()
        val episodes = StreamBetterParser.parseSeasonEpisodes(html, 1)
        assertEquals(2, episodes.size)
        assertEquals("T1 E1 - Piloto", episodes.first().name)
        assertEquals("/serie/46260/1/1", episodes.first().url)
        assertEquals(1f, episodes.first().episodeNumber)
        assertTrue(episodes.first().dateUpload > 0L)
    }

    @Test
    fun selectedKindsRespectsPreferenceFlagsAndDefaults() {
        assertEquals(
            StreamBetterKind.entries.toSet(),
            StreamBetterFilters.selectedKinds(anime = true, series = true, movie = true, dorama = true),
        )
        assertEquals(
            setOf(StreamBetterKind.ANIME, StreamBetterKind.MOVIE),
            StreamBetterFilters.selectedKinds(anime = true, series = false, movie = true, dorama = false),
        )
        assertTrue(StreamBetterFilters.selectedKinds(anime = false, series = false, movie = false, dorama = false).isEmpty())
    }

    @Test
    fun extractorCapturesHlsAndDirectVideoFromDiagnosticPayload() {
        val raw = "\"{\\\"href\\\":\\\"https://streambetter.me/serie/1/1/1?tsv=abc\\\",\\\"hlsUrl\\\":\\\"https://streambetter.me/api/proxy?t=token123\\\",\\\"videoState\\\":{\\\"currentSrc\\\":\\\"blob:https://streambetter.me/123\\\"},\\\"videos\\\":[{\\\"src\\\":\\\"\\\",\\\"currentSrc\\\":\\\"https://cdn.example.com/movie.mp4\\\",\\\"sources\\\":[]}],\\\"resources\\\":[\\\"https://cdn.example.com/ignored.jpg\\\"]}\""
        val payload = StreamBetterStreamExtractor.decodePayload(raw)
        val captured = mutableListOf<Pair<String, String>>()
        StreamBetterStreamExtractor.capturePayload(payload!!) { url, label -> captured.add(url to label) }
        assertEquals("https://streambetter.me/api/proxy?t=token123", captured[0].first)
        assertEquals("StreamBetter - HLS", captured[0].second)
        assertEquals("https://cdn.example.com/movie.mp4", captured[1].first)
        assertEquals("StreamBetter - MP4", captured[1].second)
        assertEquals(2, captured.size)
    }

    @Test
    fun sortDescendingPutsLastReleasedEpisodeFirst() {
        val episodes = listOf(
            StreamBetterEpisode("T1 E1 - A", 1f, 0L, "/serie/1/1/1", 1, 1),
            StreamBetterEpisode("T2 E3 - C", 3f, 0L, "/serie/1/2/3", 2, 3),
            StreamBetterEpisode("T2 E4 - D", 4f, 0L, "/serie/1/2/4", 2, 4),
            StreamBetterEpisode("T1 E2 - B", 2f, 0L, "/serie/1/1/2", 1, 2),
        )
        val sorted = StreamBetterParser.sortDescending(episodes)
        assertEquals(listOf("T2 E4 - D", "T2 E3 - C", "T1 E2 - B", "T1 E1 - A"), sorted.map { it.name })
    }
}
