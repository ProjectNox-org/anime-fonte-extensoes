package eu.kanade.tachiyomi.animeextension.pt.berryanimes

import keiyoushi.utils.extractNextJs
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Test
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton

class BerryAnimesTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUp() {
            // keiyoushi.utils.extractNextJs reads its Json from Injekt, absent in a plain JVM.
            Injekt.addSingleton(Json { ignoreUnknownKeys = true; isLenient = true })
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun testDeserializeModernEpisodeCardWithoutMeta() {
        val modernJson = """
        {
            "id": 12345,
            "href": "/pt-br/watch/sample-token/1-1-episodio-1",
            "title": "1. O Começo",
            "thumbnailUrl": "https://img.berryanimes.com/thumb.webp",
            "duration": "24 min",
            "releaseDate": "03 de out. de 2002",
            "releaseDateIso": "2002-10-03T00:00:00.000Z",
            "hasSubtitles": true,
            "subtitlesLabel": "Legendas em Português",
            "ageRating": "14"
        }
        """.trimIndent()

        // Verifies fix for: MissingFieldException: Field 'meta' is required for type with serial name '...EpisodeCard'
        val card = json.decodeFromString<EpisodeCard>(modernJson)
        assertEquals("/pt-br/watch/sample-token/1-1-episodio-1", card.href)
        assertEquals("1. O Começo", card.title)
        assertNull(card.meta)
        assertEquals(true, card.hasSubtitles)
        assertEquals("Legendas em Português", card.subtitlesLabel)
    }

    @Test
    fun testDeserializeLegacyEpisodeCardWithMeta() {
        val legacyJson = """
        {
            "href": "/pt-br/watch/sample-token/1-2-episodio-2",
            "title": "2. Meu Nome é Konohamaru",
            "meta": "T1 | E2 | Leg"
        }
        """.trimIndent()

        val card = json.decodeFromString<EpisodeCard>(legacyJson)
        assertEquals("/pt-br/watch/sample-token/1-2-episodio-2", card.href)
        assertEquals("2. Meu Nome é Konohamaru", card.title)
        assertEquals("T1 | E2 | Leg", card.meta)
    }

    @Test
    fun testParseModernEpisodeCardWithoutMeta() {
        val card = EpisodeCard(
            href = "/pt-br/watch/token-abc/1-1-episodio-1",
            title = "1. O Começo",
            meta = null,
            hasSubtitles = true,
            hasDub = false,
        )

        val episode = BerryAnimesHelper.parseCardInfo(card)
        assertEquals("/pt-br/watch/token-abc/1-1-episodio-1", episode.url)
        assertEquals("T1 1. O Começo", episode.name)
        assertEquals(1.0f, episode.episodeNumber, 0.001f)
        assertEquals("Legendado", episode.scanlator)
    }

    @Test
    fun testParseModernEpisodeCardWithDubAndSub() {
        val card = EpisodeCard(
            href = "/pt-br/watch/token-abc/2-5-episodio-5",
            title = "5. Batalha Decisiva",
            meta = null,
            hasSubtitles = true,
            hasDub = true,
        )

        val episode = BerryAnimesHelper.parseCardInfo(card)
        assertEquals("/pt-br/watch/token-abc/2-5-episodio-5", episode.url)
        assertEquals("T2 5. Batalha Decisiva", episode.name)
        assertEquals(5.0f, episode.episodeNumber, 0.001f)
        assertEquals("Dublado / Legendado", episode.scanlator)
    }

    @Test
    fun testParseModernEpisodeCardDubOnly() {
        val card = EpisodeCard(
            href = "/pt-br/watch/token-abc/1-10-episodio-10",
            title = "10. Inimigo Poderoso",
            meta = null,
            hasSubtitles = false,
            hasDub = true,
        )

        val episode = BerryAnimesHelper.parseCardInfo(card)
        assertEquals("/pt-br/watch/token-abc/1-10-episodio-10", episode.url)
        assertEquals("T1 10. Inimigo Poderoso", episode.name)
        assertEquals(10.0f, episode.episodeNumber, 0.001f)
        assertEquals("Dublado", episode.scanlator)
    }

    @Test
    fun testParseModernEpisodeCardWithAudioLabels() {
        val cardSub = EpisodeCard(
            href = "/pt-br/watch/token-abc/1-3-episodio-3",
            title = "3. O Treino",
            subtitlesLabel = "Legendas em Português",
        )
        val epSub = BerryAnimesHelper.parseCardInfo(cardSub)
        assertEquals("Legendado", epSub.scanlator)

        val cardDub = EpisodeCard(
            href = "/pt-br/watch/token-abc/1-4-episodio-4",
            title = "4. O Desafio",
            dubLabel = "Áudio Dublado",
        )
        val epDub = BerryAnimesHelper.parseCardInfo(cardDub)
        assertEquals("Dublado", epDub.scanlator)
    }

    @Test
    fun testParseLegacyEpisodeCardWithFullMeta() {
        val card = EpisodeCard(
            href = "/pt-br/watch/token-abc/1-1-episodio-1",
            title = "O Começo",
            meta = "T1 | E1 | Leg | Dub",
        )

        val episode = BerryAnimesHelper.parseCardInfo(card)
        assertEquals("/pt-br/watch/token-abc/1-1-episodio-1", episode.url)
        assertEquals("T1 O Começo", episode.name)
        assertEquals(1.0f, episode.episodeNumber, 0.001f)
        assertEquals("Legendado / Dublado", episode.scanlator)
    }

    @Test
    fun testParseLegacyEpisodeCardWithDubOnly() {
        val card = EpisodeCard(
            href = "/pt-br/watch/token-abc/1-1-episodio-1",
            title = "O Começo",
            meta = "T1 | E1 | Dub",
        )

        val episode = BerryAnimesHelper.parseCardInfo(card)
        assertEquals("Dublado", episode.scanlator)
        assertEquals(1.0f, episode.episodeNumber, 0.001f)
    }

    @Test
    fun testParseEpisodeCardHighEpisodeCount() {
        val card = EpisodeCard(
            href = "/pt-br/watch/naruto-classico/1-219-episodio-219",
            title = "219. A Partida",
            meta = null,
            hasSubtitles = true,
        )

        val episode = BerryAnimesHelper.parseCardInfo(card)
        assertEquals("/pt-br/watch/naruto-classico/1-219-episodio-219", episode.url)
        assertEquals("T1 219. A Partida", episode.name)
        assertEquals(219.0f, episode.episodeNumber, 0.001f)
        assertEquals("Legendado", episode.scanlator)
    }

    @Test
    fun testParseEpisodeCardEmptyMetaAndFallback() {
        val card = EpisodeCard(
            href = "/pt-br/watch/token-xyz/2-15-episodio-15",
            title = "15. A Promessa",
            meta = "",
            hasSubtitles = null,
            hasDub = null,
        )

        val episode = BerryAnimesHelper.parseCardInfo(card)
        assertEquals("T2 15. A Promessa", episode.name)
        assertEquals(15.0f, episode.episodeNumber, 0.001f)
        assertNull(episode.scanlator)
    }

    @Test
    fun testEpisodeGridDeserializationOver24Episodes() {
        val episodeCount = 219
        val episodesJson = (1..episodeCount).joinToString(",") { i ->
            """
            {
                "id": $i,
                "href": "/pt-br/watch/naruto-token/1-$i-episodio-$i",
                "title": "$i. Episódio $i",
                "thumbnailUrl": "https://img.berryanimes.com/$i.webp",
                "hasSubtitles": true
            }
            """.trimIndent()
        }

        val gridJson = """{"episodes": [$episodesJson]}"""
        val grid = json.decodeFromString<EpisodeGrid>(gridJson)

        assertEquals(219, grid.episodes.size)
        val first = grid.episodes.first()
        val last = grid.episodes.last()

        val ep1 = BerryAnimesHelper.parseCardInfo(first)
        val ep219 = BerryAnimesHelper.parseCardInfo(last)

        assertEquals("T1 1. Episódio 1", ep1.name)
        assertEquals(1.0f, ep1.episodeNumber, 0.001f)

        assertEquals("T1 219. Episódio 219", ep219.name)
        assertEquals(219.0f, ep219.episodeNumber, 0.001f)
    }

    @Test
    fun testMultiSeasonEpisodeSorting() {
        val s1e1 = EpisodeCard(href = "/pt-br/watch/hero/1-1-episodio-1", title = "1. S1E1")
        val s1e2 = EpisodeCard(href = "/pt-br/watch/hero/1-2-episodio-2", title = "2. S1E2")
        val s2e1 = EpisodeCard(href = "/pt-br/watch/hero/2-1-episodio-1", title = "1. S2E1")
        val s2e2 = EpisodeCard(href = "/pt-br/watch/hero/2-2-episodio-2", title = "2. S2E2")

        val episodes = listOf(s1e1, s1e2, s2e1, s2e2).map(BerryAnimesHelper::parseCardInfo)

        val sorted = episodes.sortedWith(
            compareByDescending<ParsedEpisodeInfo> {
                it.name.substringAfter("T").substringBefore(" ").toIntOrNull() ?: 0
            }.thenByDescending { it.episodeNumber },
        )

        assertEquals("T2 2. S2E2", sorted[0].name)
        assertEquals("T2 1. S2E1", sorted[1].name)
        assertEquals("T1 2. S1E2", sorted[2].name)
        assertEquals("T1 1. S1E1", sorted[3].name)
    }

    @Test
    fun testParseSlugSeasonEpisodeHref() {
        val s2e25 = EpisodeCard(
            href = "/pt-br/watch/0063D3994/the-apothecary-diaries-t2-e25",
            title = "25. Maomao e Maomao",
            meta = null,
            hasSubtitles = true,
        )
        val s3e1 = EpisodeCard(
            href = "/pt-br/watch/A08B287E5/the-apothecary-diaries-t3-e1",
            title = "1. Episódio 1",
            meta = null,
            hasSubtitles = true,
            hasDub = true,
        )

        val ep2 = BerryAnimesHelper.parseCardInfo(s2e25)
        assertEquals("T2 25. Maomao e Maomao", ep2.name)
        assertEquals(25.0f, ep2.episodeNumber, 0.001f)
        assertEquals("Legendado", ep2.scanlator)

        val ep3 = BerryAnimesHelper.parseCardInfo(s3e1)
        assertEquals("T3 1. Episódio 1", ep3.name)
        assertEquals(1.0f, ep3.episodeNumber, 0.001f)
        assertEquals("Dublado / Legendado", ep3.scanlator)
    }

    @Test
    fun testSlugSeasonEpisodeSorting() {
        val s1e24 = EpisodeCard(href = "/pt-br/watch/token/1-24-episodio-24", title = "24. T1")
        val s2e25 = EpisodeCard(href = "/pt-br/watch/0063D3994/the-apothecary-diaries-t2-e25", title = "25. T2")
        val s3e1 = EpisodeCard(href = "/pt-br/watch/A08B287E5/the-apothecary-diaries-t3-e1", title = "1. T3")

        val sorted = listOf(s1e24, s2e25, s3e1).map(BerryAnimesHelper::parseCardInfo).sortedWith(
            compareByDescending<ParsedEpisodeInfo> {
                it.name.substringAfter("T").substringBefore(" ").toIntOrNull() ?: 0
            }.thenByDescending { it.episodeNumber },
        )

        assertEquals("T3 1. T3", sorted[0].name)
        assertEquals("T2 25. T2", sorted[1].name)
        assertEquals("T1 24. T1", sorted[2].name)
    }

    @Test
    fun testParseSeasonsFromHtmlButtons() {
        val html = """
            <div>
                <button role="option" aria-selected="true">Temporada 1</button>
                <button role="option" aria-selected="false">Temporada 2</button>
                <button role="option" aria-selected="false">Temporada 3</button>
            </div>
        """.trimIndent()

        val otherSeasons = BerryAnimesHelper.parseSeasonsFromHtml(html, currentSeasonNumber = 1)
        assertEquals(listOf(2, 3), otherSeasons)
    }

    // === PLAYBACK & ADS AUTHORIZATION TESTS ===

    @Test
    fun testPlaybackAuthorizedStandardUserWithPreRollSlot() {
        // Real API payload for standard non-VIP user with client-side ad slot configuration:
        // Previously this caused false positive rejection ("Este episódio exige anúncio no player oficial...")
        val watchJson = """
        {
            "player": {
                "provider": "hls",
                "streamUrl": "https://media-cdn.berryanimes.com/hls/test/master.m3u8",
                "mimeType": "application/x-mpegURL",
                "streamProviderHeader": "x-berry-provider",
                "streamProviderValue": "berryanimes",
                "streamContextHeader": "x-berry-context",
                "streamContextToken": "ctx-token-12345",
                "codex_subtitle_tracks": [
                    {"url": "/subtitles/pt-BR.vtt", "label": "pt-BR"}
                ]
            },
            "ads": {
                "preRoll": true,
                "postRoll": false,
                "adFree": {
                    "active": false
                }
            }
        }
        """.trimIndent()

        val watch = json.decodeFromString<Watch>(watchJson)
        // Must authorize successfully without throwing!
        BerryAnimesHelper.checkPlaybackAuthorization(watch)
        assertNotNull(watch.player)
        assertEquals("https://media-cdn.berryanimes.com/hls/test/master.m3u8", watch.player?.streamUrl)
        assertEquals(1, watch.player?.subtitles?.size)
    }

    @Test
    fun testPlaybackAuthorizedWithMissingPreRollAndPostRoll() {
        // API response where preRoll and postRoll fields are omitted:
        // Previously defaulted to true, causing false positive rejection.
        val watchJson = """
        {
            "player": {
                "provider": "hls",
                "streamUrl": "https://media-cdn.berryanimes.com/hls/sample/master.m3u8"
            },
            "ads": {
                "adFree": {
                    "active": false
                }
            }
        }
        """.trimIndent()

        val watch = json.decodeFromString<Watch>(watchJson)
        assertNull(watch.ads?.preRoll)
        assertNull(watch.ads?.postRoll)
        BerryAnimesHelper.checkPlaybackAuthorization(watch)
    }

    @Test
    fun testPlaybackAuthorizedWithNullOrMissingAds() {
        // API response where ads object is null or missing:
        val watchJson = """
        {
            "player": {
                "streamUrl": "https://media-cdn.berryanimes.com/hls/sample/master.m3u8"
            }
        }
        """.trimIndent()

        val watch = json.decodeFromString<Watch>(watchJson)
        assertNull(watch.ads)
        BerryAnimesHelper.checkPlaybackAuthorization(watch)
    }

    @Test
    fun testPlaybackAuthorizedWithEmptyAdsObject() {
        val watchJson = """
        {
            "player": {
                "streamUrl": "https://media-cdn.berryanimes.com/hls/sample/master.m3u8"
            },
            "ads": {}
        }
        """.trimIndent()

        val watch = json.decodeFromString<Watch>(watchJson)
        assertNotNull(watch.ads)
        BerryAnimesHelper.checkPlaybackAuthorization(watch)
    }

    @Test
    fun testPlaybackBloggerProviderAuthorized() {
        // Real Blogger episode response (like One Piece):
        val watchJson = """
        {
            "player": {
                "provider": "blogger",
                "bloggerUrl": "https://www.blogger.com/video.g?token=blogger-token-xyz",
                "externalEmbedUrl": "https://www.blogger.com/video.g?token=blogger-token-xyz"
            },
            "ads": {
                "preRoll": false,
                "postRoll": false,
                "adFree": {
                    "active": false
                }
            }
        }
        """.trimIndent()

        val watch = json.decodeFromString<Watch>(watchJson)
        BerryAnimesHelper.checkPlaybackAuthorization(watch)
        assertEquals("blogger", watch.player?.provider)
        assertEquals("https://www.blogger.com/video.g?token=blogger-token-xyz", watch.player?.bloggerUrl)
    }

    @Test
    fun testPlaybackRejectedWhenAdExplicitlyRequired() {
        // When the site explicitly signals a mandatory/blocking ad wall:
        val watchJson = """
        {
            "player": {
                "streamUrl": "https://media-cdn.berryanimes.com/hls/sample/master.m3u8"
            },
            "ads": {
                "required": true,
                "adFree": {
                    "active": false
                }
            }
        }
        """.trimIndent()

        val watch = json.decodeFromString<Watch>(watchJson)
        try {
            BerryAnimesHelper.checkPlaybackAuthorization(watch)
            fail("Expected exception for explicitly required ad")
        } catch (e: IllegalStateException) {
            assertTrue(e.message?.contains("Este episódio exige anúncio no player oficial") == true)
        }
    }

    @Test
    fun testPlaybackAuthorizedWhenAdRequiredButUserIsAdFree() {
        // If site requires ad, but user has adFree active:
        val watchJson = """
        {
            "player": {
                "streamUrl": "https://media-cdn.berryanimes.com/hls/sample/master.m3u8"
            },
            "ads": {
                "required": true,
                "adFree": {
                    "active": true
                }
            }
        }
        """.trimIndent()

        val watch = json.decodeFromString<Watch>(watchJson)
        BerryAnimesHelper.checkPlaybackAuthorization(watch)
    }

    @Test
    fun testPlaybackRejectedWhenServerError() {
        val watchJson = """
        {
            "error": "Sessão expirada. Faça login novamente.",
            "player": null,
            "ads": null
        }
        """.trimIndent()

        val watch = json.decodeFromString<Watch>(watchJson)
        try {
            BerryAnimesHelper.checkPlaybackAuthorization(watch)
            fail("Expected exception for server error")
        } catch (e: IllegalStateException) {
            assertTrue(e.message?.contains("O site recusou a reprodução") == true)
        }
    }

    @Test
    fun testPlaybackRejectedWhenPlayerMissing() {
        val watchJson = """
        {
            "player": null,
            "ads": {
                "adFree": {
                    "active": false
                }
            }
        }
        """.trimIndent()

        val watch = json.decodeFromString<Watch>(watchJson)
        try {
            BerryAnimesHelper.checkPlaybackAuthorization(watch)
            fail("Expected exception when player is missing")
        } catch (e: IllegalStateException) {
            assertTrue(e.message?.contains("O site não disponibilizou o player") == true)
        }
    }

    // === HOME RAILS / DISCOVER TESTS (ISSUE #235) ===

    private val discoverRailsJson = """
        {
            "initialPage": {
                "rails": [
                    {
                        "title": "Populares no Brasil",
                        "items": [
                            {"title": "My Hero Academia: Vigilantes", "detailsHref": "/series/GPVGD9D9D/my-hero-academia-vigilantes", "coverUrl": "/images/cover1.jpg"}
                        ]
                    },
                    {
                        "title": "Lançamentos",
                        "items": [
                            {"title": "Magic Repo Man", "detailsHref": "/series/GVWFCRGO0/magic-repo-man", "coverUrl": "/images/cover2.jpg"}
                        ]
                    }
                ]
            }
        }
    """.trimIndent()

    @Test
    fun testDeserializeHomeWithInitialPageRails() {
        val home = json.decodeFromString<Home>(discoverRailsJson)
        assertNull(home.initialRails)
        assertEquals(listOf("Populares no Brasil", "Lançamentos"), home.rails.map { it.title })
        assertEquals("My Hero Academia: Vigilantes", home.rails.first().items.single().title)
        assertEquals("/series/GPVGD9D9D/my-hero-academia-vigilantes", home.rails.first().items.single().detailsHref)
    }

    @Test
    fun testDeserializeLegacyHomeWithInitialRails() {
        val legacyJson = """
            {
                "initialRails": [
                    {
                        "title": "Populares no Brasil",
                        "items": [
                            {"title": "Legacy Anime", "detailsHref": "/series/LEGACY/legacy-anime", "coverUrl": "/images/legacy.jpg"}
                        ]
                    }
                ]
            }
        """.trimIndent()
        val home = json.decodeFromString<Home>(legacyJson)
        assertNull(home.initialPage)
        assertEquals("Legacy Anime", home.rails.single().items.single().title)
        assertEquals("/series/LEGACY/legacy-anime", home.rails.single().items.single().detailsHref)
    }

    @Test
    fun testExtractHomeFromCurrentRscShapeWithExplicitPredicate() {
        val payload = buildJsonArray {
            add(1)
            add("0:$discoverRailsJson\n")
        }
        val html = "<html><body><script>self.__next_f.push($payload)</script></body></html>"
        val doc = Jsoup.parse(html)

        val home = doc.extractNextJs<Home>(::isHomePayload)
        assertNotNull(home)
        assertEquals(listOf("Populares no Brasil", "Lançamentos"), home!!.rails.map { it.title })
        assertEquals("Magic Repo Man", home.rails.last().items.single().title)
    }

    @Test
    fun testExtractLegacyHomeFromRscWithExplicitPredicate() {
        val legacyJson = """{"initialRails":[{"title":"Populares no Brasil","items":[{"title":"Anime X","detailsHref":"/series/X/x","coverUrl":"/c.jpg"}]}]}"""
        val payload = buildJsonArray {
            add(1)
            add("0:$legacyJson\n")
        }
        val doc = Jsoup.parse("<html><body><script>self.__next_f.push($payload)</script></body></html>")
        val home = doc.extractNextJs<Home>(::isHomePayload)
        assertNotNull(home)
        assertEquals("Anime X", home!!.rails.single().items.single().title)
    }

    @Test
    fun testIsHomePayloadRejectsUnrelatedObjects() {
        val unrelated = json.parseToJsonElement("""{"player":{"streamUrl":"https://example.com/a.m3u8"}}""")
        org.junit.Assert.assertFalse(isHomePayload(unrelated))
        org.junit.Assert.assertFalse(isHomePayload(json.parseToJsonElement("""{"initialPage":{}}""")))
    }

    @Test
    fun testDeserializeCatalogForSearch() {
        val catalogJson = """
            {
                "items": [
                    {"title": "One Piece", "detailsHref": "/series/GYWCQ9827/one-piece", "coverUrl": "/images/onepiece.jpg"},
                    {"title": "One Piece", "detailsHref": "/series/GYWCQ9827/one-piece", "coverUrl": "/images/onepiece.jpg"}
                ],
                "page": 1,
                "take": 24,
                "total": 1,
                "hasMore": true
            }
        """.trimIndent()
        val catalog = json.decodeFromString<Catalog>(catalogJson)
        assertTrue(catalog.hasMore)
        assertEquals(2, catalog.items.size)
        assertEquals("One Piece", catalog.items.first().title)
        assertEquals("/series/GYWCQ9827/one-piece", catalog.items.first().detailsHref)
        assertEquals(1, catalog.items.distinctBy { it.detailsHref }.size)
    }

    @Test
    fun testDeserializeStructuredDataForDetails() {
        val ldJson = """
            {
                "@context": "https://schema.org",
                "@graph": [
                    {
                        "@type": "TVSeries",
                        "name": "My Hero Academia: Vigilantes",
                        "alternateName": "ヴィジランテ",
                        "description": "Descrição",
                        "image": "https://berryanimes.com/media/banner.webp",
                        "genre": ["Action", "Adventure"],
                        "datePublished": "2025",
                        "contentRating": "14",
                        "numberOfSeasons": 2,
                        "numberOfEpisodes": 26
                    },
                    {"@type": "BreadcrumbList"}
                ]
            }
        """.trimIndent()
        val data = json.decodeFromString<StructuredData>(ldJson)
        val series = data.graph.first { it.type == "TVSeries" }
        assertEquals("My Hero Academia: Vigilantes", series.name)
        assertEquals(listOf("Action", "Adventure"), series.genre)
        assertEquals(2, series.numberOfSeasons)
        assertEquals(26, series.numberOfEpisodes)
        assertEquals("2025", series.datePublished)
    }

    @Test
    fun testDeserializeWatchPlayerWithEmbedAndSubtitles() {
        val watchJson = """
            {
                "player": {
                    "provider": "blogger",
                    "embed_url": "https://berryanimes.com/embed/abc",
                    "codex_subtitle_tracks": [{"url": "/subs/pt-BR.vtt", "label": "pt-BR"}]
                },
                "ads": {"required": false}
            }
        """.trimIndent()
        val watch = json.decodeFromString<Watch>(watchJson)
        assertEquals("https://berryanimes.com/embed/abc", watch.player?.embedUrl)
        assertEquals("berryanimes", watch.player?.streamProviderValue)
        assertEquals("x-berry-context", watch.player?.streamContextHeader)
        assertEquals("pt-BR", watch.player?.subtitles?.single()?.label)
        BerryAnimesHelper.checkPlaybackAuthorization(watch)
    }

    // === DETAIL COVER / POSTER PRESERVATION TESTS (ISSUE #255) ===

    @Test
    fun testPreservesCatalogPosterOverSoloLevelingBanner() {
        val catalogPoster = "https://berryanimes.com/images/S/pv-target-images/4c1923e2b6c8a373c29e86096e732747cd3553a57d08642af40bff3010858575/cover.jpg"
        val detailBanner = "https://berryanimes.com/media/anime-artwork/banner-1796178331380-e4aa9e8a-f3ea-49f8-b7fe-dedc47205cb2.webp"

        assertTrue(BerryAnimesHelper.isNonPosterArtworkUrl(detailBanner))
        assertTrue(BerryAnimesHelper.isLikelyPosterCover(catalogPoster, detailBanner))
        assertEquals(
            catalogPoster,
            BerryAnimesHelper.resolveDetailThumbnailUrl(
                existingThumbnailUrl = catalogPoster,
                detailImageUrl = detailBanner,
                allowBannerFallback = false,
            ),
        )
    }

    @Test
    fun testPreservesCatalogPosterOverPvBannerEpisodeThumbAndTmdbBackdrop() {
        val poster = "https://berryanimes.com/images/S/pv-target-images/490368aa/cover.jpg"
        val pvBanner = "https://berryanimes.com/images/S/pv-target-images/490368aa/banner.jpg"
        val episodeThumb = "https://media-cdn.berryanimes.com/animes/solo-leveling/episodes/s01e7-5/releases/av1-v2-cmx62bj1k000159qkvsogh6b1/thumbnail.jpg"
        val tmdbPoster = "https://image.tmdb.org/t/p/w780/xZUtYSnQ0RggHTrHcTk1fho2Ptz.jpg"
        val tmdbBackdrop = "https://image.tmdb.org/t/p/w1280/tDM4UAaHxMrvODGIUj9ZixmyVmw.jpg"

        assertTrue(BerryAnimesHelper.isNonPosterArtworkUrl(pvBanner))
        assertTrue(BerryAnimesHelper.isNonPosterArtworkUrl(episodeThumb))
        assertTrue(BerryAnimesHelper.isNonPosterArtworkUrl(tmdbBackdrop))
        assertEquals(poster, BerryAnimesHelper.resolveDetailThumbnailUrl(poster, pvBanner))
        assertEquals(poster, BerryAnimesHelper.resolveDetailThumbnailUrl(poster, episodeThumb))
        assertEquals(tmdbPoster, BerryAnimesHelper.resolveDetailThumbnailUrl(tmdbPoster, tmdbBackdrop))
    }

    @Test
    fun testDirectDetailsParseDerivesPvCoverOrSuppressesBannerAndEpisodeFrame() {
        val pvBanner = "https://berryanimes.com/images/S/pv-target-images/490368aa/banner.jpg"
        val derivedCover = "https://berryanimes.com/images/S/pv-target-images/490368aa/cover.jpg"
        val artworkBanner = "https://berryanimes.com/media/anime-artwork/banner-1796178331380-e4aa9e8a-f3ea-49f8-b7fe-dedc47205cb2.webp"
        val episodeFrame = "https://media-cdn.berryanimes.com/animes/attack-on-titan/episodes/s01e00/thumbnail.jpg"

        assertEquals(derivedCover, BerryAnimesHelper.derivePosterFromBannerUrl(pvBanner))
        assertNull(BerryAnimesHelper.derivePosterFromBannerUrl(artworkBanner))
        assertNull(BerryAnimesHelper.derivePosterFromBannerUrl("https://image.tmdb.org/t/p/w1280/tDM4UAaHxMrvODGIUj9ZixmyVmw.jpg"))
        assertEquals(derivedCover, BerryAnimesHelper.resolveDetailThumbnailUrl(null, pvBanner, allowBannerFallback = false))
        assertNull(BerryAnimesHelper.resolveDetailThumbnailUrl(null, artworkBanner, allowBannerFallback = false))
        assertNull(BerryAnimesHelper.resolveDetailThumbnailUrl(null, episodeFrame, allowBannerFallback = false))
        assertEquals(artworkBanner, BerryAnimesHelper.resolveDetailThumbnailUrl(null, artworkBanner, allowBannerFallback = true))
    }

    @Test
    fun testCatalogCoverSelfHealsPreviouslySavedBannerAndDeepLinks() {
        val banner = "https://berryanimes.com/media/anime-artwork/banner-1796178331380-e4aa9e8a-f3ea-49f8-b7fe-dedc47205cb2.webp"
        val soloCover = "/images/S/pv-target-images/4c1923e2b6c8a373c29e86096e732747cd3553a57d08642af40bff3010858575/cover.jpg"
        val soloFullCover = "https://berryanimes.com$soloCover"
        val items = listOf(
            Card(
                title = "Solo Leveling: Arise",
                detailsHref = "/series/OTHER1234/solo-leveling-arise",
                coverUrl = "/images/S/pv-target-images/0000/cover.jpg",
            ),
            Card(
                title = "Solo Leveling",
                detailsHref = "/series/GRFXB4A1T/solo-leveling",
                coverUrl = soloCover,
            ),
        )

        // Banner saved in library must trigger lookup and heal back to vertical poster
        org.junit.Assert.assertFalse(BerryAnimesHelper.isLikelyPosterCover(banner, banner))
        assertEquals(soloCover, BerryAnimesHelper.findMatchingCoverUrl(items, "/pt-br/series/GRFXB4A1T/solo-leveling", "Solo Leveling"))
        // Slug change still matches via publicId
        assertEquals(soloCover, BerryAnimesHelper.findMatchingCoverUrl(items, "/pt-br/series/GRFXB4A1T/renamed-slug", "Outro Título"))
        // Unique exact title fallback when path and publicId differ
        assertEquals(soloCover, BerryAnimesHelper.findMatchingCoverUrl(items, "/pt-br/series/UNKNOWN/foo", "Solo Leveling"))
        // Non-poster catalog entry is ignored
        val pollutedItems = listOf(Card("Solo Leveling", "/series/GRFXB4A1T/solo-leveling", banner))
        assertNull(BerryAnimesHelper.findMatchingCoverUrl(pollutedItems, "/pt-br/series/GRFXB4A1T/solo-leveling", "Solo Leveling"))

        assertEquals(
            soloFullCover,
            BerryAnimesHelper.resolveDetailThumbnailUrl(
                existingThumbnailUrl = banner,
                detailImageUrl = banner,
                catalogCoverUrl = soloFullCover,
                allowBannerFallback = false,
            ),
        )
    }

    @Test
    fun testExtractSoloLevelingStructuredMetadataFromRealDetailSnippet() {
        val soloHtml = """
            <html>
            <head>
                <meta property="og:image" content="https://berryanimes.com/media/anime-artwork/banner-1796178331380-e4aa9e8a-f3ea-49f8-b7fe-dedc47205cb2.webp"/>
                <script type="application/ld+json">
                {
                    "@context": "https://schema.org",
                    "@graph": [
                        {
                            "@type": "TVSeries",
                            "name": "Solo Leveling",
                            "alternateName": "俺だけレベルアップな件",
                            "image": "https://berryanimes.com/media/anime-artwork/banner-1796178331380-e4aa9e8a-f3ea-49f8-b7fe-dedc47205cb2.webp",
                            "genre": ["Animation", "Action & Adventure", "Sci-Fi & Fantasy"],
                            "contentRating": "16",
                            "datePublished": "2024",
                            "numberOfEpisodes": 26,
                            "numberOfSeasons": 2
                        }
                    ]
                }
                </script>
            </head>
            <body></body>
            </html>
        """.trimIndent()

        val doc = Jsoup.parse(soloHtml, "https://berryanimes.com/pt-br/series/GRFXB4A1T/solo-leveling")
        val metadata = BerryAnimesHelper.extractStructuredMetadata(doc)
        assertNotNull(metadata)
        assertEquals("Solo Leveling", metadata!!.name)
        assertTrue(BerryAnimesHelper.isNonPosterArtworkUrl(metadata.image))
        assertNull(BerryAnimesHelper.resolveDetailThumbnailUrl(null, metadata.image, allowBannerFallback = false))
    }
}
