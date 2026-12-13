package io.github.ta3hrj.elm.core

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CamerasTest {
    @Test
    fun camerasAreKeptAsM3uTextAndReadBack() {
        var list = Cameras.add(emptyList(), "Salon, ön", " rtsp://admin:s3cret@192.168.1.20:554/stream1 ")
        list = Cameras.add(list, "  ", "http://192.168.1.30:1984/api/stream.mp4?src=kapi")
        assertTrue(list[1].name.endsWith(" 2"))
        val text = Cameras.toText(list)
        assertTrue(text.startsWith("#EXTM3U\n"))
        assertEquals(list, Cameras.fromText(text))
        assertEquals("Salon, ön", Cameras.fromText(text)[0].name)
        assertEquals("rtsp://admin:s3cret@192.168.1.20:554/stream1", Cameras.fromText(text)[0].url)
        assertTrue(Cameras.fromText("").isEmpty())
        // On screen the login is hidden.
        assertEquals("rtsp://***:***@192.168.1.20:554/stream1", Cameras.shown(list[0]))
    }

    @Test
    fun onlyCameraLikeAddressesAreAccepted() {
        assertNull(Cameras.problem("rtsp://192.168.1.20/live"))
        assertNull(Cameras.problem("rtsp://u:p@cam.local:8554/salon"))
        assertNull(Cameras.problem("https://cam/stream.m3u8"))
        assertNotNull(Cameras.problem(""))
        assertNotNull(Cameras.problem("192.168.1.20/live"))
        assertNotNull(Cameras.problem("ftp://cam/x"))
        assertNotNull(Cameras.problem("rtsp://"))
        assertNotNull(Cameras.problem("rtsp://cam/a b"))
    }

    @Test
    fun aCameraListLoadsWithoutAnyDownload() = runBlocking {
        val text = Cameras.toText(listOf(Camera("Salon", "rtsp://cam1/live"), Camera("Kapı", "rtsp://cam2/live")))
        // A client that could not reach anything: the list must not need it.
        val http = OkHttpClient.Builder().addInterceptor { error("no network expected") }.build()
        val loaded = PlaylistLoader(http, "test").load(PlaylistSource.Cameras(text))
        assertEquals(listOf("Salon", "Kapı"), loaded.channels.map { it.name })
        assertTrue(loaded.channels.all { it.group == Cameras.group() })
        assertTrue(loaded.epgUrls.isEmpty())
        assertNull(PlaylistSource.Cameras(text).userAgent)
    }
}
