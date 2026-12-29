package eu.kanade.tachiyomi.animeextension.pt.anitsu

import keiyoushi.utils.parseAs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionsTest {
    private val root = "Animes/Letra M/Monogatari Series/08. Koyomimonogatari"
    private val paths = listOf("Fansub A/01 [720p].mkv", "Fansub B/01 [1080p].mp4", "Versão 3/01 [480p].mkv")

    @Test
    fun collectionTitle() {
        val item = Series("08. Koyomimonogatari", root.substringBeforeLast('/'), 0, "anime")
        assertEquals("Koyomimonogatari", item.displayTitle)
        assertEquals(root, item.folder)
        assertEquals("Monogatari Series • Ordem 08", item.collection)
        for (name in listOf("08. Outra obra", "07-Ghost", "2.5-jigen no Ririsa", "009 Re-Cyborg")) {
            assertEquals(name, Series(name, "Animes/0-9", 0, "anime").displayTitle)
        }
    }

    @Test
    fun versions() {
        val group = groupVersions(paths, true).single()
        assertEquals(3, group.size)
        assertEquals("Episódio 01 · 3 versões", groupTitle(group))
        assertEquals(3, groupVersions(paths, false).size)
        assertEquals(paths[1], orderedVersions(group, "best").first())
        assertEquals(paths[0], orderedVersions(group, "720").first())
        assertEquals(paths[1], orderedVersions(group, "1080").first())
        assertEquals(1, groupVersions(listOf("[A] Obra - 01 [720p].mkv", "[B] Obra - 01 [1080p].mkv"), true).size)
    }

    @Test
    fun keepAmbiguousFilesSeparate() {
        val files = listOf("S01E01.mkv", "S02E01.mkv", "OVA/01.mkv", "Especial/01.mkv", "NCOP 01.mkv", "01.5.mkv", "01.mkv", "Filme/01.mkv", "Parte A/01.mkv", "Parte B/01.mkv", "Outra obra - 01.mkv", "01 - Parte 2.mkv")
        assertEquals(files.size, groupVersions(files, true).size)
        assertEquals(2, groupVersions(listOf("Fansub A/OVA 01.mkv", "Fansub B/OVA 01.mkv"), true).size)
    }

    @Test
    fun pathsSurvivePlayback() {
        AnitsuTest.setup()
        val files = listOf("A + #1/01.mkv", "B & C/01%.mp4")
        val url = episodePath(root, files)
        assertEquals(files.map { "$root/$it" }, videoPaths(url))
        assertEquals(url, episodePath(root, files.reversed()))
        assertEquals("$root/01.mkv", episodePath(root, listOf("01.mkv")))
        assertEquals(listOf("$root/01.mkv"), videoPaths("$root/01.mkv"))
        assertTrue(videoPaths(url).all { it.startsWith("$root/") })
    }

    @Test
    fun sameNumberWithDifferentReleaseNames() {
        val variants = listOf(
            "Fansub A/[A] Koyomimonogatari - 01 [BD 1080p][ABCDEF12].mkv",
            "Fansub B/Koyomimonogatari - Episódio 1 (720p).mp4",
            "Versão 3/Koyomimonogatari - 001v2 [HEVC].mkv",
        )
        val groups = groupVersions(variants, true)
        assertEquals(1, groups.size)
        assertEquals("Episódio 01 · 3 versões", groupTitle(groups.single()))
        assertEquals(variants.sorted(), groups.single())
        assertEquals(3, groupVersions(variants, false).size)
    }

    @Test
    fun avoidMergingDifferentStories() {
        val paths = listOf(
            "S01E01.mkv", "S02E01.mkv", "01.5.mkv", "01.mkv",
            "01 - Extra.mkv", "01 - Começo.mkv", "01 - Fim.mkv",
            "Filme 01.mkv", "01-02.mkv", "OVA/01.mkv", "OAD/01.mkv",
        )
        assertEquals(paths.size, groupVersions(paths, true).size)
    }

    @Test
    fun koyomimonogatari() {
        val files = (1..12).flatMap {
            val n = it.toString().padStart(2, '0')
            val title = when (it) {
                1 -> "Koyomi Stone"
                12 -> "Koyomi Dead"
                else -> "Koyomi $n"
            }
            listOf(
                "Versão BD/Koyomimonogatari $n - $title.mkv",
                "[Tadaima Fansub] Koyomimonogatari [BD][1080p]/[Tadaima Fansub] Koyomimonogatari - $n [1080p][ABCDEF12].mkv",
            )
        }
        val groups = groupVersions(files, true)
        assertEquals(12, groups.size)
        assertTrue(groups.all { it.size == 2 })
        assertEquals("Episódio 01 · 2 versões · Koyomi Stone", groupTitle(groups.first()))
        assertEquals("Episódio 12 · 2 versões · Koyomi Dead", groupTitle(groups.last()))
        assertEquals(files.sorted(), groups.flatten().sorted())
        assertEquals(24, groupVersions(files, false).size)
    }

    @Test
    fun playerFileNames() {
        val tadaima = "[Tadaima Fansub] Koyomimonogatari [BD][1080p][FLAC][10bits]/[Tadaima Fansub] Koyomimonogatari 08 [BD][1080p][FLAC][10bits][1D5C8281].mkv"
        val bd = "Versão BD/Koyomimonogatari 08 - Koyomi Mountain.mkv"
        val versions = groupVersions(listOf(tadaima, bd), true)
        assertEquals(1, versions.size)
        assertEquals(versions, groupVersions(listOf(tadaima, bd), true, "Koyomimonogatari"))
        assertEquals(1080, videoResolution(tadaima))
        assertEquals(listOf("Tadaima Fansub · BD · 1080p · FLAC · 10bits", "Versão BD"), versionLabels(listOf(tadaima, bd)))
        assertEquals(2, versionLabels(listOf("BD/01.mkv", "BD/01.mp4")).distinct().size)
        assertEquals("Episódio 08 · 2 versões · Koyomi Mountain", groupTitle(versions.single()))
    }

    @Test
    fun otherSeries() {
        val files = listOf(
            "Versão BD/Obra 86 S02E03 - Amanhã.mkv",
            "[Grupo A] Obra 86 [1080p]/[Grupo A] Obra 86 S02E03 [720p].mp4",
            "Versão TV/Obra 86 S01E03.mkv",
            "Versão TV/Obra 86 S02E03.5.mkv",
            "Extras/Obra 86 S02E03.mkv",
        )
        assertEquals(listOf(2, 1, 1, 1), groupVersions(files, true).map { it.size })
        val mixed = listOf(
            "Versão BD/07-Ghost 03 - Teste.mkv",
            "Legendado/[Grupo] 07-Ghost - 3 [HDTV].mkv",
            "Dublado/07-Ghost Ep. 003 [720p].mp4",
        )
        assertEquals(1, groupVersions(mixed, true).size)
        assertEquals(2, groupVersions(listOf("Versão A/Obra 01 - Dia.mkv", "Versão B/Obra 01 - Noite.mkv"), true).size)
    }

    @Test
    fun fractionalNumbersAndNumberedSeries() {
        assertEquals(1.5f, groupNumber(listOf("01.5.mkv")))
        assertEquals(1.5f, groupNumber(listOf("01,5.mkv")))
        val title = "Zom 100 - Zombie ni Naru made ni Shitai 100 no Koto"
        val paths = listOf("Versão BD/$title 08 - Dia.mkv", "Legendado/08.mkv", "Dublado/$title 09.mkv")
        val groups = groupVersions(paths, true, title)
        assertEquals(listOf(2, 1), groups.map { it.size })
        assertEquals(8f, groupNumber(groups.first(), title))
        assertEquals("Episódio 08 · 2 versões · Dia", groupTitle(groups.first(), title))
    }

    @Test
    fun twoParallelEditionsWithDifferentTags() {
        val files = (1..12).flatMap {
            val n = it.toString().padStart(2, '0')
            listOf(
                "Versão BD/Koyomimonogatari $n - Koyomi Wind.mkv",
                "[Tadaima Fansub] Koyomimonogatari [BD][1080p][FLAC][10bits]/[Tadaima Fansub] Koyomimonogatari $n [BD][1080p][FLAC][10bits][1D5C8281].mkv",
            )
        }
        for (suffix in listOf("", "[Hi10P]", "[RAW 1080p]", "[1920x1080][FLAC 2.0]")) {
            val paths = files.map { it.replace("[10bits]", "[10bits]$suffix") }
            val groups = groupVersions(paths.reversed(), true, "Koyomimonogatari")
            assertEquals(12, groups.size)
            assertEquals(paths.chunked(2).map { it.sorted() }.toSet(), groups.toSet())
            assertEquals((1..12).map { it.toFloat() }, groups.map { groupNumber(it, "Koyomimonogatari")!! }.sorted())
            assertEquals(24, groupVersions(paths, false, "Koyomimonogatari").size)
        }
    }

    @Test
    fun parallelFoldersNeedEvidenceOfEditions() {
        val folders = listOf("Temporada 1", "Temporada 2", "Parte A", "Parte B", "OVA", "Extras")
        val paths = folders.flatMap { folder -> (1..4).map { "$folder/Obra $it.mkv" } }
        assertEquals(paths.size, groupVersions(paths, true, "Obra").size)
        val editions = (1..4).flatMap { listOf("Versão BD/Obra $it.mkv", "[Grupo] Obra [Edição completa][Remux]/[Grupo] Obra $it.mkv") }
        assertEquals(4, groupVersions(editions, true, "Obra").size)
        assertEquals(7, groupVersions(editions.dropLast(1), true, "Obra").size)
        assertEquals(9, groupVersions(editions + "[Grupo] Obra [Edição completa][Remux]/Obra 1.mp4", true, "Obra").size)
    }

    @Test
    fun unicodeEditionNamesKeepOriginalPaths() {
        val files = listOf("Versa\u0303o BD/Obra 01 - Título.mkv", "[Grupo] Obra [BD]/[Grupo] Obra\u00a001 [BD][720p].mp4")
        assertEquals(listOf(files.sorted()), groupVersions(files, true, "Obra"))
    }

    @Test
    fun cloudDirectoryPairsAndPlaybackPaths() {
        AnitsuTest.setup()
        val title = "Koyomimonogatari"
        val names = "Stone Flower Sand Water Wind Tree Tea Mountain Torus Seed Nothing Dead".split(" ")
        val hashes = "FEAA2894 38221B77 562BE1EC B126E684 55C1CF77 37D6D153 F25E390E 1D5C8281 0494A2FB A506915D B6C00875 1FFB0C51".split(" ")
        val folders = """{"files":[{"name":"[Tadaima Fansub] Koyomimonogatari [BD][1080p][FLAC][10bits]","is_directory":true},{"name":"Versão BD","is_directory":true}]}"""
            .parseAs<Directory>().files.map { it.name }
        for (codec in listOf("[FLAC]", "FLAC]")) {
            val pairs = names.mapIndexed { index, subtitle ->
                val n = (index + 1).toString().padStart(2, '0')
                listOf(
                    "${folders[0]}/[Tadaima Fansub] $title $n [BD][1080p]${codec}[10bits][${hashes[index]}].mkv",
                    "${folders[1]}/$title $n - Koyomi $subtitle.mkv",
                )
            }
            val paths = pairs.map { it.first() } + pairs.map { it.last() }
            val groups = groupVersions(paths, true, title)
            assertEquals(codec, 12, groups.size)
            assertEquals(24, groupVersions(paths, false, title).size)
            for ((index, group) in groups.withIndex()) {
                val n = (index + 1).toString().padStart(2, '0')
                assertEquals(pairs[index].toSet(), group.toSet())
                assertEquals("Episódio $n · 2 versões · Koyomi ${names[index]}", groupTitle(group, title))
                val videos = videoPaths(episodePath(root, group))
                assertEquals(pairs[index].map { "$root/$it" }.toSet(), videos.toSet())
                assertEquals(listOf("Tadaima Fansub · BD · 1080p · FLAC · 10bits", "Versão BD"), versionLabels(orderedVersions(videos, "best")))
            }
        }
    }

    @Test
    fun onlyRepairTechnicalTags() {
        val paths = listOf("Versão BD/Anime 02.mkv", "Fansub B/Anime 02 [720p]AAC][8bits].mkv")
        assertEquals(1, groupVersions(paths, true, "Anime").size)
        assertEquals(2, groupVersions(paths.map { it.replace("AAC]", "Outro]") }, true, "Anime").size)
    }

    @Test
    fun equivalentSeasonAndEpisodeNotation() {
        val versions = listOf(
            "Fansub A/Obra S02E03.mkv",
            "Fansub B/Obra 2x03.mp4",
            "Versão BD/Temporada 02/Obra EP_003.mkv",
            "Dublado/Season 2/Obra [03] [1080p].mkv",
            "Legendado/T02/03.webm",
        )
        val separate = listOf("Obra S01E03.mkv", "Obra 2x03.5.mkv", "OVA/Obra 2x03.mkv", "Obra 2x03-04.mkv")
        val groups = groupVersions(versions + separate, true, "Obra")
        assertEquals(versions.sorted(), groups.first())
        assertEquals(5, groups.size)
        assertEquals(3f, groupNumber(groups.first(), "Obra"))
        assertEquals("T2 · Episódio 03 · 5 versões", groupTitle(groups.first(), "Obra"))
        assertEquals(3.5f, groupNumber(listOf("Obra 2x03.5.mkv"), "Obra"))
        assertEquals(versions.size, groupVersions(versions, false, "Obra").size)
    }

    @Test
    fun numberedBracketsDoNotConsumeTechnicalLabels() {
        val files = listOf("Versão A/[03].mkv", "Fansub B/EP_003.mp4", "Versão C/03.webm")
        assertEquals(1, groupVersions(files, true).size)
        val tags = listOf("[1080p].mkv", "[2021].mkv", "[720p].mp4", "[ABCDEF12].mkv")
        assertEquals(tags.size, groupVersions(tags, true).size)
    }

    @Test
    fun arbitrarySiblingFoldersWithMatchingEpisodes() {
        val paths = (1..6).flatMap {
            val n = it.toString().padStart(2, '0')
            listOf("Estrela Azul/Obra - $n.mkv", "Reencode por Sol/EP_$n.mp4", "Equipe Lua/Obra [$n].mkv")
        }
        val groups = groupVersions(paths.reversed(), true, "Obra")
        assertEquals(paths.chunked(3).map { it.sorted() }.toSet(), groups.toSet())
        assertEquals(paths.size, groupVersions(paths, false, "Obra").size)
        assertEquals(3, versionLabels(groups.first()).distinct().size)
        val numeric = (1..4).flatMap { listOf("Equipe Azul/$it.mkv", "Equipe Rosa/$it.mp4") }
        assertEquals(4, groupVersions(numeric, true, "Obra").size)
    }

    @Test
    fun sameCountDoesNotProveSameEpisodes() {
        val folders = listOf("Arco A", "Arco B", "Cour 1", "Cour 2", "OVA", "Extras", "1", "2")
        val files = folders.flatMap { folder -> (1..4).map { "$folder/$it.mkv" } }
        assertEquals(files.size, groupVersions(files, true, "Obra").size)
        val offset = (1..4).flatMap { listOf("Azul/$it.mkv", "Vermelho/${it + 1}.mkv") }
        assertEquals(offset.size, groupVersions(offset, true, "Obra").size)
        val stories = (1..4).flatMap { listOf("Azul/Série A - $it.mkv", "Rosa/Série B - $it.mkv") }
        assertEquals(stories.size, groupVersions(stories, true, "Coleção").size)
    }

    @Test
    fun desktopClientExamples() {
        val cure = "[Aenianos]_Futari_wa_Pretty_Cure_01_[960x720][290930D1].mkv"
        assertEquals(1f, groupNumber(listOf(cure), "Futari wa Pretty Cure"))
        assertEquals(720, videoResolution(cure))
        assertEquals(1, groupVersions(listOf(cure, "Versão BD/01.mp4"), true, "Futari wa Pretty Cure").size)
        val bt = "Temporada 1/[Fansub] Bt X - S01E12 [1080p].mkv"
        assertEquals(1, groupVersions(listOf(bt, "Dublado/S01E12.mkv"), true, "B't X").size)
        val season = "2nd Season/[Anitsu] Seihantai na Kimi to Boku 2nd Season - 01.mkv"
        val groups = groupVersions(listOf(season, "Dublado/2x01.mp4", "Temporada 1/01.mkv"), true, "Seihantai na Kimi to Boku")
        assertEquals(2, groups.size)
        assertEquals("T2 · Episódio 01 · 2 versões", groupTitle(groups.first(), "Seihantai na Kimi to Boku"))
        assertEquals(null, groupNumber(listOf("Kimi no Na wa [BD 1080p].mkv"), "Kimi no Na wa"))
    }

    @Test
    fun seasonCanBeInDifferentLevels() {
        val episodes = (1..4).map {
            listOf(
                "Equipe Azul/Obra S02E0$it.mkv",
                "Equipe Verde/Obra 2x0$it.mp4",
                "Equipe Rosa/Temporada 02/[Fansub] Obra EP_00$it [720p].mkv",
                "Season 2/Equipe Roxa/0$it.mkv",
            )
        }
        val seasonOne = (1..4).map { "Equipe Rosa/Temporada 01/0$it.mkv" }
        val groups = groupVersions(episodes.flatten() + seasonOne, true, "Obra")
        assertEquals(8, groups.size)
        assertEquals(episodes.map { it.sorted() }, groups.take(4))
        assertEquals(seasonOne, groups.drop(4).flatten())
    }

    @Test
    fun tvEditionsAndOvas() {
        val pairs = (1..25).map {
            val n = it.toString().padStart(2, '0')
            val end = if (it == 25) "_Final" else ""
            listOf(
                "01. B'T X [Season 1] [Guardioes do Universo]/[GdU] B'tX - TV $n [C579BEA3].AVI",
                "01. B'T X [Season 1] [Seisenshi]/[Seisenshi]_B'tX_$n${end}_-_[DVD][09D9900A].mkv",
            )
        }
        val ova = "02. B'T X Neo [OVAs] [Guardiões do Universo]/[GdU] B'tX Neo - OVA 01 [5DC5A46A].AVI"
        val files = pairs.flatten() + ova
        val groups = groupVersions(files, true, "B T X")
        assertEquals(pairs + listOf(listOf(ova)), groups)
        assertEquals(25f, groupNumber(groups[24], "B T X"))
        assertEquals(51, groupVersions(files, false, "B T X").size)
    }

    @Test
    fun ovaNumberWithoutMerging() {
        val files = listOf("A/Obra - OVA 14 [ABC00123].avi", "B/Obra - OVA 14.mkv", "Obra - 14.mkv")
        assertEquals(3, groupVersions(files, true, "Obra").size)
        assertEquals(14f, groupNumber(listOf(files.first()), "Obra"))
    }

    @Test
    fun precureReleaseSuffixes() {
        val folder = "[2008.0] Yes! Precure 5 GoGo! [TV]/[Aenianos]_Yes_Pretty_Cure_5_Go_Go_"
        val tags = "_[1920x1080[hi10p][BFC5CCC6].mkv"
        assertEquals(10f, groupNumber(listOf(folder + "10v2" + tags), "Precure"))
        assertEquals(48f, groupNumber(listOf(folder + "48_FINAL" + tags), "Precure"))
        assertEquals(49f, groupNumber(listOf("[Aenianos]_Futari_wa_Pretty_Cure_49_FINAL_[960x720][579CE636].mkv"), "Precure"))
        assertEquals(2, groupVersions(listOf("A/01 - Final.mkv", "B/01 - Início.mkv"), true).size)
    }

    @Test
    fun numericTitleWithDifferentPunctuation() {
        val title = "86 Eighty-Six"
        val folder = "[Anitsu] 86 Eighty Six S01 [BD 1080p x265 Opus] [DUAL]"
        val files = (1..23).map {
            val n = it.toString().padStart(2, '0')
            "$folder/[Anitsu] 86 - Eighty-Six - S01E$n [BD 1080p x265 Opus] [DUAL][1F6BCE59].mkv"
        }
        val groups = groupVersions(files, true, title)
        assertEquals((1..23).map { it.toFloat() }, groups.map { groupNumber(it, title) })
        assertEquals(2f, groupNumber(listOf("02 - Outro - S01E09.mkv"), title))
    }

    @Test
    fun rangeEditionsAndCombinedEpisodes() {
        val root = "1. Naruto [TV]/Naruto "
        val files = listOf(
            "001-220 [BD USA]/[Naruto][121][BDRIP][1080P] - RMZ by Weguer.mkv",
            "001-220 [HMAX]/Naruto.E121.Titulo.1080p.HMAX.WEB-DL.mkv",
            "001-220 [Crunchyroll]/Naruto 105-130/121 Título.mkv",
            "001-220 [Shakaw]/Naruto_-_Ep_121_[ShaKaw][C6A70157].avi",
            "121-220 [Dattebayo Brasil]/[Dattebayo Brasil] Naruto - 121 [B08B67AF].avi",
        ).map { root + it }
        val separate = listOf(
            "001-220 [Shakaw]/Naruto_-_Ep_121-122_[ShaKaw].avi",
            "121-220 [Dattebayo]/Naruto - 121-122-123.avi",
            "001-093 [A]/Naruto - 121.avi",
            "001-220 [B]/Naruto 01-25/121 Título.mkv",
        ).map { root + it }
        val groups = groupVersions(files + separate, true, "Naruto")
        assertEquals(files.sorted(), groups.first())
        assertEquals(5, groups.size)
        assertTrue(files.all { groupNumber(listOf(it), "Naruto") == 121f })
        assertEquals(9, groupVersions(files + separate, false, "Naruto").size)
    }

    @Test
    fun splitBatchesAndExplicitSeasons() {
        val files = listOf(
            "[Anitsu] 86 Eighty Six S01 [BD 1080p]/[Anitsu] 86 - Eighty-Six - S01E23 [DUAL].mkv",
            "[ANSK] 86 Eighty-Six [BD 1080p]/86 - Eighty Six BD 12-23/[#AnimeNSK]_86_-_Eighty_Six_-_23_Final_[BD_1920x1080]_[HEVC_10Bit]_(6D961234).mkv",
        )
        val groups = groupVersions(files + files.first().replace("S01", "S02"), true, "86 Eighty-Six")
        assertEquals(files.sorted(), groups.first())
        assertEquals(2, groups.size)
        assertEquals(23f, groupNumber(groups.first(), "86 Eighty-Six"))
    }

    @Test
    fun datedSeriesAndPartialReleases() {
        val files = listOf(
            "[OMDA] Bleach [DVD]/[omda]_Bleach_01v2.avi",
            "[Okaeri] Bleach [Incompleto]/[Okaeri]_Bleach_01_(640x480_XviD).[7D0E8715].avi",
            "Bleach.1080p.BD/Bleach.S01.1080p/Bleach.001.1080p.BD.VIZ.mkv",
        ).map { "[2004] Bleach/$it" }
        val separate = listOf(
            "[2004] Bleach/[Okaeri] Bleach/[Okaeri]_Bleach_01_02_(640x480_XviD).[7D0E8715].avi",
            "[2004] Bleach/Arco B/Bleach - 01.mkv",
            "[2022] Bleach/[Grupo] Bleach/Bleach - 01.mkv",
            "[2004] Bleach/OVA/Bleach - 01.mkv",
        )
        val groups = groupVersions(files + separate, true, "Bleach")
        assertEquals(files.sorted(), groups.first())
        assertEquals(5, groups.size)
    }

    @Test
    fun taggedSeriesAndSubtitles() {
        val files = listOf(
            "[Mirai]_Death_Note [DVD]/[Mirai]_Death_Note_37_[Final]_[DVD-RIP].[848x480].[x264-AAC].[12A93BB9].mp4",
            "[Grupo] Death Note [DVD]/Grupo - Death Note 37 Final - DVD 396p [4A1D9F8C].mkv",
            "Death Note [BD DUB 1080p]/Death Note E37 - Novo Mundo.mkv",
        ).map { "[2006] Death Note/$it" }
        val group = groupVersions(files, true, "Death Note").single()
        assertEquals("Episódio 37 · 3 versões · Novo Mundo", groupTitle(group, "Death Note"))
    }

    @Test
    fun datedSequelsAndNumberedTitles() {
        val files = listOf(
            "[Aenianos]_Yes_Pretty_Cure_5/[Aenianos]_Yes_Pretty_Cure_5_42_[704x396].mkv",
            "Yes Precure 5 - 01 ~ 49 [1080p]/[Erai-raws] Yes Precure 5 - 42 [1080p].mkv",
        ).map { "[2007.0] Yes! Precure 5 [TV]/$it" }
        assertEquals(42f, groupNumber(listOf(files.last()), "Precure"))
        assertEquals(1, groupVersions(files, true, "Precure").size)
        val editions = listOf(
            "FMAB [Grupo]/Fullmetal Alchemist꞉ Brotherhood - 64 [1080p].mkv",
            "FMAB [PA]/[PA]_Full_Metal_Alchemist_2_-_64_FIM_[HDTV].mkv",
        ).map { "[2009.1] Fullmetal Alchemist Brotherhood/$it" }
        assertEquals(64f, groupNumber(groupVersions(editions, true, "Fullmetal Alchemist").single(), "Fullmetal Alchemist"))
    }

    @Test
    fun mainSeasonAndOvaSubdirectories() {
        val files = listOf(
            "Hunter x Hunter [DVD]/Hunter x Hunter (1999) - 01 [DVD].mkv",
            "Hunter x Hunter Season 1 + OVAs [Okaeri]/[okaeri]_hunter_x_hunter_01_(640x480_XviD).[3F17BE44].avi",
            "Hunter x Hunter Season 1 + OVAs [MDAN]/1. Hunter x Hunter/[MDAN] Hunter x Hunter 01.avi",
        )
        val ova = "Hunter x Hunter Season 1 + OVAs [MDAN]/2. Yorkshin/Hunter x Hunter OVA 01.avi"
        assertEquals(listOf(files.sorted(), listOf(ova)), groupVersions(files + ova, true, "Hunter x Hunter"))
    }

    @Test
    fun titlesInsideConfirmedEpisodeRanges() {
        val root = "Naruto 001-220 [CR]/Naruto 01-130/"
        val titles = listOf("026 Reportagem Especial", "116 360 Graus", "117 Perder Não é Uma Opção")
        val files = titles.flatMap {
            val n = it.take(3)
            listOf("$root$it.mkv", "Naruto 001-220 [HMAX]/Naruto.E$n.Uma.Opção.1080p.HMAX.mkv")
        }
        assertEquals(files.chunked(2).map { it.sorted() }, groupVersions(files, true, "Naruto"))
        val special = listOf("A/OVA 01.mkv", "B/OVA 01.mkv", "01 - Especial.mkv", "01.mkv")
        assertEquals(4, groupVersions(special, true).size)
    }

    @Test
    fun missingSubtitleSpaceAndCourName() {
        val files = listOf("[2006] Death Note/[A] Death Note/Death Note E08 -Ofuscação.mkv", "[2006] Death Note/[B] Death Note/Death Note 08.avi")
        assertEquals("Episódio 08 · 2 versões · Ofuscação", groupTitle(groupVersions(files, true, "Death Note").single(), "Death Note"))
        val cour = listOf("[Kyoshiro] Bleach - Sennen Kessen Hen - Episódio 14.mkv", "[WF] BLEACH꞉ Sennen Kessen-hen - 14.mkv")
            .map { "[2023] Bleach - Sennen Kessen-hen - Ketsubetsu-tan/[Grupo ${it.take(3).drop(1)}]/$it" }
        assertEquals(1, groupVersions(cour, true, "Bleach").size)
    }

    @Test
    fun datedWorksDoNotMergeOnMatchingSequences() {
        val files = listOf("[2003] Obra", "[2009] Obra").flatMap { folder -> (1..4).map { "$folder/Obra 0$it.mkv" } }
        assertEquals(8, groupVersions(files, true, "Obra").size)
    }

    @Test
    fun datedSubseriesKeepContextInGroupedTitles() {
        val root = "[2026] Bleach - Sennen Kessen-hen - Kashin-tan/"
        val files = listOf(
            root + "[Kyoshiro] Bleach/[Kyoshiro] Bleach - Sennen Kessen Hen - Episódio 50 [1080p].mkv",
            root + "[WF] Bleach/[WF] BLEACH꞉ Sennen Kessen-hen - 50 END [WEB-DL CR 1080p x264 AAC][4F12C861].mkv",
        )
        val group = groupVersions(files, true, "Bleach").single()
        assertEquals("Episódio 50 · 2 versões · Sennen Kessen-hen - Kashin-tan", groupTitle(group, "Bleach"))
    }

    @Test
    fun catalogPunctuationIsNotAnEditionMarker() {
        for (title in listOf("Nanaka 6-17", "[2002.1] .hack - Sign [TV - S1]")) {
            val files = listOf("Versão BD/$title 08 - Nome.mkv", "[Grupo] $title [BD][1080p]/[Grupo] $title 08 [BD][1080p].mkv")
            assertEquals(1, groupVersions(files, true, title).size)
        }
    }

    @Test
    fun numberedFilesWithoutAlternatives() {
        val root = "Bleach [Anime]/[2004] Bleach"
        val video = "$root/Bleach.1080p.BD/Bleach.S02.1080p/Bleach.052.1080p.BD.VIZ.OPUS2.0.x265.DUAL-Mattmurdock.mkv"
        val label = groupTitle(listOf(video), "Bleach")
        assertTrue(label.contains("Episódio 52"))
        assertTrue('/' !in label && "2004" !in label)
        assertEquals(52f, groupNumber(listOf(video), "Bleach"))
        val pairs = listOf("[OMDA] Bleach [DVD]/[omda]_Bleach_52-53.avi", "[Okaeri] Bleach/[Okaeri]_Bleach_52_53_(640x480_XviD).[B7A1D78D].avi")
            .map { "$root/$it" }
        assertEquals(2, groupVersions(pairs, true, "Bleach").size)
        val labels = pairs.map { groupTitle(listOf(it), "Bleach") }
        assertTrue(labels.all { it.startsWith("Episódios 52–53") })
        assertEquals(2, labels.distinct().size)
        assertEquals("Episódios 203–205", groupTitle(listOf("Naruto - 203-204-205.avi"), "Naruto"))
    }

    @Test
    fun bleachMovieAndSpecialLabels() {
        val movie = "Bleach [Anime]/[2010] Bleach Movie 4 - Jigoku-hen/"
        val files = listOf("[omda] Bleach Jigoku Hen - Filme 4 [4E42EF70].avi", "Bleach.the.Movie.4.Hell.Verse.2010.1080p.MPLY.WEB-DL.mkv")
        val labels = files.map { groupTitle(listOf(movie + it), "Bleach") }
        assertTrue(labels.all { it.startsWith("Filme 4 · Jigoku-hen") && '/' !in it })
        assertEquals(2, labels.distinct().size)
        assertEquals("Live action · Bleach", groupTitle(listOf("Bleach [Live Action]/Bleach.2018.1080p.NF/Bleach.2018.1080p.NF.mkv"), "Bleach"))
        val special = "Bleach [Anime]/[2004] Bleach Especial - Memories in the Rain/[Okaeri]_Bleach_Memories_in_the_Rain_e_Gotei_13_[D47A8D69].avi"
        assertEquals("Especial · Memories in the Rain · Okaeri", groupTitle(listOf(special), "Bleach"))
        assertEquals(null, groupNumber(listOf("2018 - Bleach.mkv"), "Bleach"))
        assertEquals(null, groupNumber(listOf("Bleach.Movie.4.2010.1080p.mkv"), "Bleach"))
    }
}
