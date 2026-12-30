package io.github.ta3hrj.elm.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Runs on the JVM and on iOS: the parts where the platforms could differ (regular expressions, Unicode, addresses). */
class SharedCodeTest {
    @Test
    fun readsAPlaylist() {
        val list = "\uFEFF#EXTM3U url-tvg=\"http://guide.example/x.xml\"\r\n" +
            "#EXTINF:-1 tvg-id=\"trt1\" tvg-logo=\"http://l.example/1.png\" group-title=\"Ulusal, TR\",TRT 1 HD\r\n" +
            "#EXTVLCOPT:http-user-agent=Agent/1\r\nhttp://host.example/live/u/p/1.ts\r\n"
        val result = M3uParser.parsePlaylist(list.lineSequence())
        assertEquals(listOf("http://guide.example/x.xml"), result.epgUrls)
        val channel = result.channels.single()
        assertEquals("TRT 1 HD", channel.name)
        assertEquals("Ulusal, TR", channel.group)
        assertEquals("Agent/1", channel.userAgent)
    }

    @Test
    fun searchIgnoresCaseAndAccents() {
        assertEquals("cocuk", SearchText.normalize("ÇOCUK"))
        assertEquals("istanbul isik", SearchText.normalize(" İSTANBUL  ışık "))
    }

    @Test
    fun tellsFilmsFromChannels() {
        fun kind(url: String, name: String = "x") = M3uVod.classify(Channel(name, "g", url))
        assertEquals(M3uVod.Kind.LIVE, kind("http://h.example/live/u/p/1.ts"))
        assertEquals(M3uVod.Kind.MOVIE, kind("http://h.example/movie/u/p/1.mkv"))
        assertEquals(M3uVod.Kind.EPISODE, kind("http://h.example/a.mp4", "Dizi S01 E02"))
        assertTrue(AdultContent.isAdultCategory("Yetişkin +18"))
    }

    @Test
    fun hidesLogins() {
        assertEquals("http://h.example/live/***/***/1.ts", Redact.text("http://h.example/live/user/pass/1.ts"))
        assertEquals("rtsp://***:***@192.168.1.2/a", Redact.text("rtsp://user:pass@192.168.1.2/a"))
    }

    @Test
    fun buildsAddresses() {
        val server = XtreamClient.normalizeServer("Host.example:8080/panel/get.php?username=a")!!
        assertEquals("http://host.example:8080/panel/", server.toString())
        assertEquals("http://host.example:8080/panel/p%20%2F%C3%A7+/x", server.plus("p /ç+").plus("x").toString())
        assertEquals("http://host.example:8080/panel/a?q=%26%2B%20%3D", server.plus("a").withQuery("q", "&+ =").toString())
        assertEquals("http://h.example/", WebUrl.parse("http://h.example:80").toString())
        assertNull(WebUrl.parse("ftp://h.example"))
        assertNull(WebUrl.parse("http://h.example:99999"))
        assertEquals("çay", WebUrl.decode("%C3%A7ay"))
    }

    @Test
    fun decodesGuideTexts() {
        assertEquals("Haber Bülteni", decodeBase64Text("SGFiZXIgQsO8bHRlbmk="))
    }
}
