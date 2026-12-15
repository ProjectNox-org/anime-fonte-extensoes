package eu.kanade.tachiyomi.animeextension.pt.redecanais.htmlproxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedeCanaisUrlTest {
    @Test
    fun recognizesCurrentAndLegacyHosts() {
        assertTrue("redecanais.plus".isRedeCanaisHost())
        assertTrue("www.redecanais.plus".isRedeCanaisHost())
        assertTrue("redecanaisby.cfd".isRedeCanaisHost())
        assertTrue("www.redecanaisby.cfd".isRedeCanaisHost())
        assertFalse("example.com".isRedeCanaisHost())
        assertFalse("evilredecanais.com".isRedeCanaisHost())
    }

    @Test
    fun rewritesMirrorHostsToBaseHost() {
        assertEquals(
            "https://redecanaisby.cfd/flash-lista-de-episodios_0000038db.html?audio=dub",
            "https://www.redecanais.plus/flash-lista-de-episodios_0000038db.html?audio=dub"
                .toRedeCanaisHost("redecanaisby.cfd"),
        )
        assertEquals(
            "https://redecanaisby.cfd/player3/server.php?vid=1.mp4",
            "https://www.redecanaisby.cfd/player3/server.php?vid=1.mp4"
                .toRedeCanaisHost("redecanaisby.cfd"),
        )
    }

    @Test
    fun keepsExternalUrls() {
        val external = "https://cdn.example.com/video.mp4"
        assertEquals(external, external.toRedeCanaisHost("redecanaisby.cfd"))
    }
}
