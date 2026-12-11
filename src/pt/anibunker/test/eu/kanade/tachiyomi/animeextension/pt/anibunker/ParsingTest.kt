package eu.kanade.tachiyomi.animeextension.pt.anibunker

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val BASE = "https://www.anibunker.com"

class ParsingTest {
    private fun doc(body: String) = Jsoup.parse(body, "$BASE/animes")

    private fun card(href: String, title: String) = """
        <a href="$href"><div class="perfil--content" title="$title">
        <div class="perfil--img"><img src="https://i.ibb.co/x/a.webp" alt="a"></div>
        <div class="perfil--info"><h3>$title</h3></div></div></a>
    """

    @Test
    fun `catalog cards give path, title and cover`() {
        val entry = doc(card("/anime/knights-magic", "Knight's &amp; Magic")).catalogEntries().single()
        assertEquals("/anime/knights-magic", entry.path)
        assertEquals("Knight's & Magic", entry.title)
        assertEquals("https://i.ibb.co/x/a.webp", entry.cover)
    }

    @Test
    fun `release cards point to the anime, not the episode, without repeats`() {
        val html = card("/anime/dandivine-episodio-10-legendado", "Dandivine") +
            card("/anime/dandivine-episodio-9-dublado", "Dandivine")
        assertEquals(listOf("/anime/dandivine"), doc(html).catalogEntries().map { it.path })
    }

    private fun pager(current: Int, last: Int) = doc(
        """<ul class="pagination"><li><a href="?page=1">❮❮</a></li>
        <li class="active"><a href="?page=$current">$current</a></li>
        <li><a href="?page=$last">❯❯</a></li></ul>""",
    )

    @Test
    fun `next page exists only before the last one`() {
        assertTrue(pager(1, 242).hasNextCatalogPage())
        assertFalse(pager(242, 242).hasNextCatalogPage())
        assertFalse(doc("""<div class="pags"></div>""").hasNextCatalogPage())
    }

    @Test
    fun `episode tracks come from the selector`() {
        val page = doc(
            """<input id="idContent" type="hidden" value="6992"><input id="vpp" type="hidden" value="30">
            <input id="order" type="hidden" value="1">
            <select name="type" id="eps--select"><option value="1">legendado</option><option value="0">dublado</option></select>""",
        )
        val config = page.episodeConfig()!!
        assertEquals("6992", config.id)
        assertEquals(30, config.pageSize)
        assertEquals("1", config.order)
        assertEquals(listOf(Track("1", "legendado"), Track("0", "dublado")), config.tracks)
        assertEquals(null, doc("<p></p>").episodeConfig())
    }

    @Test
    fun `episode path follows the site pattern`() {
        assertEquals("/anime/reborn-episodio-13-dublado", episodePath("/anime/reborn", "13", "dublado"))
    }

    @Test
    fun `players come from the buttons of the episode page`() {
        val page = doc(
            """<div id="videoContainer" data-video-id="53736"></div>
            <button data-player-id="native" class="player--button">Nativo</button>
            <button data-player-id="url_hd_2" class="player--button">HD 2</button>
            <button data-player-id="url_hd_3" class="player--button">HD 3</button>""",
        )
        assertEquals(
            listOf(Player("native", "53736", "Nativo"), Player("url_hd_2", "53736", "HD 2")),
            page.players(),
        )
        assertEquals(emptyList<Player>(), doc("<p></p>").players())
    }

    @Test
    fun `player answer is turned into the right kind of link`() {
        assertEquals(
            Link.Direct("https://hugh.cdn.rumble.cloud/a/0t9mB.aaa.mp4?u=0&b=0"),
            playerLink("url_hd", "https://hugh.cdn.rumble.cloud/a/0t9mB.aaa.mp4"),
        )
        assertEquals(
            Link.Direct("https://rr3.googlevideo.com/videoplayback?expire=1&ip=2"),
            playerLink("native", "https://rr3.googlevideo.com/videoplayback?expire=1&amp;ip=2"),
        )
        assertEquals(
            Link.Direct("https://videos4.sendvid.com/a.mp4?validto=1"),
            playerLink("sendvid", "https://videos4.sendvid.com/a.mp4?validto=1"),
        )
        assertEquals(
            Link.Blogger("https://www.blogger.com/video.g?token=AD6v5dxIJl&origin=d2g1"),
            playerLink("token", "xIJl&amp;origin=d2g1"),
        )
        assertEquals(Link.Mega("https://mega.nz/embed/16hggCQB#DVIG"), playerLink("url_mega", "16hggCQB#DVIG"))
        assertEquals(Link.Drive("1baFza"), playerLink("url_drive", "1baFza"))
        assertEquals(Link.Embed("https://fsst.online/embed/1104140/"), playerLink("url_hd_2", "https://fsst.online/embed/1104140/"))
        assertEquals(null, playerLink("url_hd", ""))
    }

    @Test
    fun `playerjs embed lists each quality`() {
        val html = """new Playerjs({ file:"[360p]https://a.online/get_file/1_360p.mp4/,[1080p]https://a.online/get_file/1.mp4/", });"""
        assertEquals(
            listOf("360p" to "https://a.online/get_file/1_360p.mp4/", "1080p" to "https://a.online/get_file/1.mp4/"),
            playerJsFiles(html),
        )
        assertEquals(emptyList<Pair<String, String>>(), playerJsFiles("<html></html>"))
    }

    @Test
    fun `native link resolution comes from the itag`() {
        assertEquals("720p", itagQuality("https://rr3.googlevideo.com/videoplayback?id=1&itag=22&source=blogger"))
        assertEquals("360p", itagQuality("https://rr3.googlevideo.com/videoplayback?itag=18"))
        assertEquals(null, itagQuality("https://hugh.cdn.rumble.cloud/a.mp4?u=0&b=0"))
    }

    @Test
    fun `latest dubs are only the cards of that home section`() {
        val home = doc(
            """<section><h2 class="section--header">Últimas atualizações</h2><div class="section--body">""" +
                card("/anime/koori-episodio-11-legendado", "Koori") +
                """</div></section><section><h2 class="section--header">Últimas dublagens adicionadas</h2><div class="section--body">""" +
                card("/anime/reborn-episodio-13-dublado", "Reborn") +
                card("/anime/reborn-episodio-12-dublado", "Reborn") +
                "</div></section>",
        )
        assertEquals(listOf("/anime/reborn"), home.latestDubs().map { it.path })
    }

    @Test
    fun `status text maps to known states`() {
        val page = doc("""<div class="field-info"><strong>Status: </strong><span>Finalizado</span></div>""")
        assertEquals("Finalizado", page.info("Status"))
        assertEquals(null, page.info("Ano"))
    }

    @Test
    fun `sub and dub of the same number become one episode`() {
        val sub = listOf(EpisodeDto(JsonPrimitive(2)), EpisodeDto(JsonPrimitive(1), JsonPrimitive("Início")))
        val dub = listOf(EpisodeDto(JsonPrimitive(1)))
        val merged = mergeTracks(listOf("legendado" to sub, "dublado" to dub))
        assertEquals(
            listOf(
                Episode("2", "", listOf("legendado")),
                Episode("1", "Início", listOf("legendado", "dublado")),
            ),
            merged,
        )
        assertEquals(listOf("Legendado", "Dub e Sub"), merged.map { it.label })
        assertEquals("Dublado", mergeTracks(listOf("dublado" to dub)).single().label)
    }

    @Test
    fun `episode url does not change when a dub shows up later`() {
        val before = Episode("14", "", listOf("legendado")).url("/anime/reborn")
        val after = Episode("14", "", listOf("legendado", "dublado")).url("/anime/reborn")
        assertEquals("/anime/reborn-episodio-14-legendado", before)
        assertEquals(before, after)
        assertEquals("/anime/reborn-episodio-14-dublado", Episode("14", "", listOf("dublado")).url("/anime/reborn"))
    }

    @Test
    fun `both audio pages are tried, preferred first`() {
        val sub = "legendado" to "/anime/reborn-episodio-13-legendado"
        val dub = "dublado" to "/anime/reborn-episodio-13-dublado"
        assertEquals(listOf(sub, dub), episodePages(sub.second, "legendado"))
        assertEquals(listOf(dub, sub), episodePages(sub.second, "dublado"))
        assertEquals(listOf(sub, dub), episodePages(dub.second, "legendado"))
    }

    private fun episodes(range: IntRange) = range.map { EpisodeDto(JsonPrimitive(it)) }

    private fun fetched(pageSize: Int, answer: (Int) -> List<EpisodeDto>) = runBlocking {
        var calls = 0
        val result = allEpisodes(pageSize) {
            check(++calls < 10) { "endless paging" }
            answer(it)
        }
        result.map { it.number.content.toInt() }
    }

    @Test
    fun `episode pages are read until a short one`() {
        assertEquals((1..5).toList(), fetched(2) { listOf(episodes(1..2), episodes(3..4), episodes(5..5))[it - 1] })
    }

    @Test
    fun `episode paging stops when the site repeats the last page`() {
        assertEquals(listOf(1, 2), fetched(2) { episodes(1..2) })
    }
}
