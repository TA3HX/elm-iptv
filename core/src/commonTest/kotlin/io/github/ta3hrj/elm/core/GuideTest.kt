package io.github.ta3hrj.elm.core

import okio.Buffer
import okio.GzipSink
import okio.IOException
import okio.buffer
import okio.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The guide reader, archive times and subtitles as iOS uses them; also run on the JVM. */
class GuideTest {
    private val guide = """<?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE tv [ <!ENTITY a "x"> ]>
        <!-- a > comment -->
        <tv><channel id="TRT1.tr"><display-name>TRT 1 HD</display-name><icon src="a>b"/></channel>
        <programme start="20261108210000 +0300" stop="20261108220000 +0300" channel="trt1.tr">
          <title lang='tr'>Ana &amp; Haber &#199;</title><br><desc><![CDATA[<b>Kış</b>]]></desc></programme>
        <programme start="20261108220000 +0300" stop="20261108230000 +0300" channel="TRT1.tr"><title>&a; Film</title></programme></tv>"""

    private fun read(source: Buffer): EpgImportResult = GuideReader().import(
        SimpleXml(SimpleXml.unzipped(source)), listOf(EpgChannelRef("u1", "TR: TRT 1", null)), 0, Long.MAX_VALUE,
    )

    @Test
    fun readsAGuide() {
        val plain = read(Buffer().writeUtf8(guide))
        assertEquals(listOf(EpgLink("u1", "TRT1.tr")), plain.links)
        assertEquals(listOf("Ana & Haber Ç", "&a; Film"), plain.programmes.map { it.title })
        assertEquals("<b>Kış</b>", plain.programmes.first().description)
        assertEquals(1_794_160_800_000L, plain.programmes.first().start)

        val zipped = Buffer()
        GzipSink(zipped).buffer().use { it.writeUtf8(guide) }
        assertEquals(plain, read(zipped))
    }

    @Test
    fun aBrokenFileEndsInsteadOfFillingTheMemory() {
        assertTrue(read(Buffer().writeUtf8("<html><body>no guide")).programmes.isEmpty())
        assertFailsWith<IOException> { read(Buffer().writeUtf8("<tv a=\"" + "x".repeat(3_000_000))) }
        assertFailsWith<IOException> { read(Buffer().writeUtf8("<a>".repeat(5_000))) }
    }

    @Test
    fun aDeclarationNeverReadsAheadIntoTheGuide() {
        val filler = "<programme start=\"20261108210000\" stop=\"20261108220000\" channel=\"x\"><title>Long, without a bracket</title></programme>"
        val rest = guide.substringAfter("-->")
        val long = "<tv><channel id=\"TRT1.tr\"><display-name>TRT 1 HD</display-name></channel>" + filler.repeat(20_000) + rest.substringAfter("</channel>")
        for (declaration in listOf(
            "<!DOCTYPE tv>", "<!DOCTYPE tv SYSTEM \"a>b[.dtd\">",
            "<!DOCTYPE tv [ <!-- don't > ]> stop --> <!ENTITY a \"x]>\"> ]>",
        )) {
            assertEquals(listOf("Ana & Haber Ç", "&a; Film"), read(Buffer().writeUtf8(declaration + long)).programmes.map { it.title }, declaration)
        }
    }

    @Test
    fun namesNeverCarryALogin() {
        val names = M3uParser.parse(
            "#EXTM3U\nhttps://a.example/news.ts?token=DEMO\nhttp://a.example/DEMO/secret/12.ts\nhttp://a.example/DEMO/hunter2\n" +
                "http://u:DEMO@a.example/index.m3u8\n#EXTINF:-1,\nhttp://a.example/x/DEMO9f3k2l8.ts\n#EXTINF:-1,http://a.example/?k=DEMO\nhttp://a.example/?k=DEMO\nhttp://DEMO.ts",
        ).also { assertEquals("https://a.example/news.ts?token=DEMO", it.first().streamUrl) }.map { it.name }
        assertEquals("news", names.first())
        assertEquals(7, names.size)
        assertTrue(names.drop(1).all { it.takeLast(2).toInt() in 2..7 }, names.toString())
    }

    @Test
    fun countsDaysLikeACalendar() {
        assertEquals(951_782_400_000L, XmltvTime.parse("20000229000000"))
        assertEquals(1_709_251_199_000L, XmltvTime.parse("20240229235959"))
        assertEquals(DateParts(2024, 2, 29, 23, 59, 59), dateParts(1_709_251_199_000L, "UTC"))
        assertEquals(DateParts(2026, 11, 8, 21, 0, 0), dateParts(1_794_160_800_000L, "Europe/Istanbul"))
    }

    @Test
    fun archiveAddresses() {
        val start = 1_794_160_800_000L
        assertEquals(
            "http://h.tv:8080/timeshift/u/p/65/2026-11-08:21-00/12.ts",
            Catchup.archiveUrl("http://h.tv:8080/live/u/p/12.ts", "xc", null, start, start + 3_600_000, start, "Europe/Istanbul"),
        )
        assertEquals(
            "http://f.tv/a/index-1794160800-3600.m3u8?token=x",
            Catchup.archiveUrl("http://f.tv/a/index.m3u8?token=x", "flussonic", null, start, start + 3_600_000, start),
        )
    }

    @Test
    fun subtitles() {
        val query = SubtitleQuery.parse("TR | The Matrix (1999) 4K")
        assertEquals("The Matrix" to 1999, query.name to query.year)
        assertEquals("Dark S01E02", SubtitleQuery.of("x", "Dark · S1 E2").label)
        val text = SubtitleText.parse("1\n00:00:01,000 --> 00:00:02,500\n<i>Merhaba</i>\n")
        assertEquals("Merhaba", text.at(1_500).single().text)
        assertNull(text.at(3_000).firstOrNull())
        assertTrue("00:00:01,000 --> 00:00:02,500" in text.toSrt())
        assertEquals("German", languageName("de", english = true))
        assertEquals("Almanca", languageName("de", english = false))
        assertEquals("İngilizce", languageName("en", english = false))
    }
}
