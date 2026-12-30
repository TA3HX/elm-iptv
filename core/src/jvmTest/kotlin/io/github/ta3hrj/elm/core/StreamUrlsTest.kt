package io.github.ta3hrj.elm.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamUrlsTest {
    @Test
    fun camerasAreRtspAndOnlyHttpCanBeRecorded() {
        assertTrue(StreamUrls.isRtsp("rtsp://user:pass@192.168.1.20:554/stream1"))
        assertTrue(StreamUrls.isRtsp(" RTSP://cam/live "))
        assertFalse(StreamUrls.isRtsp("http://host/live/u/p/1.ts"))
        assertTrue(StreamUrls.isHttp("http://host/1.ts"))
        assertTrue(StreamUrls.isHttp("HTTPS://host/1.m3u8"))
        assertFalse(StreamUrls.isHttp("rtsp://cam/live"))
        assertFalse(StreamUrls.isHttp("udp://@239.0.0.1:1234"))
        assertFalse(StreamUrls.isHttp("/home/me/list.m3u"))
    }

    @Test
    fun cameraEntriesInAnM3uListBecomeChannels() {
        val list = """
            #EXTM3U
            #EXTINF:-1 group-title="Kameralar",Salon
            rtsp://admin:s3cret@192.168.1.20:8554/salon
            #EXTINF:-1 group-title="Kameralar",Kapı
            rtsp://192.168.1.21/live
        """.trimIndent()
        val channels = M3uParser.parse(list)
        assertEquals(listOf("Salon", "Kapı"), channels.map { it.name })
        assertEquals(listOf("Kameralar", "Kameralar"), channels.map { it.group })
        assertTrue(channels.all { StreamUrls.isRtsp(it.streamUrl) })
    }

    @Test
    fun cameraPasswordsAreHiddenInLogs() {
        assertEquals("rtsp://***:***@192.168.1.20:8554/salon", Redact.text("rtsp://admin:s3cret@192.168.1.20:8554/salon"))
        val out = Redact.text("Playback failed: rtsp://admin:s3cret@cam/live (timeout)")
        assertFalse("s3cret" in out)
        assertEquals("rtmp://***:***@h/app", Redact.text("rtmp://u:p@h/app"))
    }
}
