package eu.kanade.tachiyomi.animeextension.pt.animexhd

import android.content.SharedPreferences
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import org.junit.Assert.assertEquals
import org.junit.Test
import sun.misc.Unsafe
import java.lang.reflect.Proxy

class AnimeXHDTest {

    private fun fakePrefs(stored: Map<String, String> = emptyMap()): SharedPreferences = Proxy.newProxyInstance(
        SharedPreferences::class.java.classLoader,
        arrayOf(SharedPreferences::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getString" -> stored[args[0] as String] ?: (args[1] as? String)
            "getBoolean" -> args[1] as Boolean
            "getInt" -> args[1] as Int
            "getLong" -> args[1] as Long
            "getFloat" -> args[1] as Float
            "contains" -> stored.containsKey(args[0] as String)
            "getAll" -> stored
            else -> null
        }
    } as SharedPreferences

    private class TestAnimeXHD : AnimeXHD() {
        override val name: String get() = "AnimeXHD"
        override val lang: String get() = "pt-BR"
        override val baseUrl: String get() = "https://animexhd.xyz"
        override val id: Long get() = 2L
        override val preferences: SharedPreferences get() = testPrefsProvider()
        fun sortVideosForTest(videos: List<Video>): List<Video> = videos.sortVideos()
        fun prefValuesForTest(): List<String> = listOf(
            prefQualityKey,
            prefQualityDefault,
            videoSortPrefKey,
            videoSortPrefDefault,
        )
    }

    private fun allocateSource(prefs: SharedPreferences = fakePrefs()): TestAnimeXHD {
        testPrefsProvider = { prefs }
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = field.get(null) as Unsafe
        return unsafe.allocateInstance(TestAnimeXHD::class.java) as TestAnimeXHD
    }

    @Test
    fun `quality preference properties are safe before subclass init`() {
        val source = allocateSource()

        assertEquals(
            listOf("quality_selection", "best", "quality_selection", "best"),
            source.prefValuesForTest(),
        )
    }

    @Test
    fun `sortHosters does not throw NPE on initialized DooPlay subclass`() {
        val source = allocateSource()
        val hosters = listOf(
            Hoster(hosterUrl = "https://animexhd.xyz/ep1#1", hosterName = "Legendado"),
            Hoster(hosterUrl = "https://animexhd.xyz/ep1#2", hosterName = "Dublado"),
        )

        val sorted = with(source) { hosters.sortHosters() }

        assertEquals(listOf("Legendado", "Dublado"), sorted.map { it.hosterName })
    }

    @Test
    fun `sortVideos prefers highest resolution when default is best`() {
        val source = allocateSource()
        val videos = listOf(
            Video(
                videoUrl = "https://rr1.googlevideo.com/videoplayback?itag=18",
                videoTitle = "Blogger - Legendado - 360p",
            ),
            Video(
                videoUrl = "https://rr1.googlevideo.com/videoplayback?itag=22",
                videoTitle = "Blogger - Legendado - 720p",
            ),
        )

        val sorted = source.sortVideosForTest(videos)

        assertEquals(
            listOf("Blogger - Legendado - 720p", "Blogger - Legendado - 360p"),
            sorted.map { it.videoTitle },
        )
    }

    companion object {
        private var testPrefsProvider: () -> SharedPreferences = { error("prefs not initialized") }
    }
}
