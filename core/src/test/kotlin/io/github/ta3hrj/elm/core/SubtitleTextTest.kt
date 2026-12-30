package io.github.ta3hrj.elm.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleTextTest {
    private fun SubtitleText.shown(at: Long) = at(at).map { it.text }

    @Test
    fun readsSubRipWithTagsAndWindowsLineEnds() {
        val file = "\uFEFF1\r\n00:00:01,000 --> 00:00:03,500\r\n{\\an8}<i>Merhaba</i>\r\ndünya &amp; ötesi\r\n\r\n2\r\n01:00:00,000 --> 01:00:02,000\r\nGeç\r\n"
        val text = SubtitleText.parse(file)
        assertEquals(emptyList<String>(), text.shown(999))
        assertEquals(listOf("Merhaba\ndünya & ötesi"), text.shown(1_000))
        assertEquals(listOf("Merhaba\ndünya & ötesi"), text.shown(3_499))
        assertEquals(emptyList<String>(), text.shown(3_500))
        assertEquals(listOf("Geç"), text.shown(3_601_000))
    }

    @Test
    fun readsWebVttWithoutHours() {
        val text = SubtitleText.parse("WEBVTT\n\n00:05.000 --> 00:07.000 align:start\n<v Neo>Hi\n")
        assertEquals(listOf("Hi"), text.shown(6_000))
    }

    @Test
    fun missingBlankLineDoesNotShowTheNextNumber() {
        val text = SubtitleText.parse("1\n00:00:01,000 --> 00:00:02,000\nA\n2\n00:00:03,000 --> 00:00:04,000\nB\n")
        assertEquals(listOf("A"), text.shown(1_500))
        assertEquals(listOf("B"), text.shown(3_500))
    }

    @Test
    fun aLongLineStaysWhileShorterOnesComeAndGo() {
        val text = SubtitleText.parse("1\n00:00:01,000 --> 00:01:00,000\nSign\n\n2\n00:00:02,000 --> 00:00:03,000\nA\n\n3\n00:00:04,000 --> 00:00:05,000\nB\n")
        assertEquals(listOf("Sign", "A"), text.shown(2_500))
        assertEquals(listOf("Sign"), text.shown(3_500))
        assertEquals(listOf("Sign"), text.shown(30_000))
    }

    @Test
    fun somethingElseHasNoLines() = assertTrue(SubtitleText.parse("<html>404</html>").cues.isEmpty())

    @Test
    fun writesACleanFileThatReadsTheSame() {
        val text = SubtitleText.parse("9\n01:02:03,040 --> 01:02:05,000\n<i>Şimdi</i>\nikinci\n\n")
        val file = text.toSrt()
        assertEquals("\uFEFF1\n01:02:03,040 --> 01:02:05,000\nŞimdi\nikinci\n\n", file)
        assertEquals(text.cues, SubtitleText.parse(file).cues)
    }
}
