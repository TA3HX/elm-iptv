package io.github.ta3hrj.elm.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RedactTest {
    @Test
    fun hidesLoginsInAddresses() {
        assertEquals("http://host:8080/live/***/***/123.ts", Redact.text("http://host:8080/live/erhan/s3cret/123.ts"))
        assertEquals("http://host/movie/***/***/55.mp4", Redact.text("http://host/movie/erhan/s3cret/55.mp4"))
        assertEquals("http://host/timeshift/***/***/120/2026-11-13:20-00/9.ts", Redact.text("http://host/timeshift/u/p/120/2026-11-13:20-00/9.ts"))
        assertEquals("http://host/get.php?username=***&password=***&type=m3u", Redact.text("http://host/get.php?username=erhan&password=s3cret&type=m3u"))
        assertEquals("https://***:***@host/list.m3u", Redact.text("https://erhan:s3cret@host/list.m3u"))
    }

    @Test
    fun hidesLoginsInShortXtreamAddresses() {
        assertEquals("http://host:8080/***/***/123.ts", Redact.text("http://host:8080/erhan/s3cret/123.ts"))
        assertEquals("https://host/***/***/123", Redact.text("https://host/erhan/s3cret/123"))
        assertEquals("GET http://h/***/***/9.m3u8?x=1 failed", Redact.text("GET http://h/erhan/s3cret/9.m3u8?x=1 failed"))
        assertEquals("Failed: http://h/***/***/9.", Redact.text("Failed: http://h/erhan/s3cret/9."))
        assertEquals("http://host/logos/tr/trt1.png", Redact.text("http://host/logos/tr/trt1.png"))
    }

    @Test
    fun hidesTokensAndHeadersButKeepsTheRestReadable() {
        val text = "java.io.IOException: GET http://h/x?token=abc123&q=1 failed; Authorization: Bearer abcdefghijkl12345"
        val out = Redact.text(text)
        assertFalse("abc123" in out)
        assertFalse("abcdefghijkl12345" in out)
        assertEquals("java.io.IOException: GET http://h/x?token=***&q=1 failed; Authorization: Bearer ***", out)
    }

    @Test
    fun leavesOrdinaryTextAlone() {
        val text = "java.net.SocketException: Connection reset\n\tat java.net.SocketInputStream.read(SocketInputStream.java:215)"
        assertEquals(text, Redact.text(text))
        assertEquals("Kanal 12 HD", Redact.text("Kanal 12 HD"))
    }
}
