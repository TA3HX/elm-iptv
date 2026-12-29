package io.github.ta3hrj.elm.player

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class OnlineSubtitleOverlayTest {
    private val turkish = Locale.forLanguageTag("tr")

    @Test
    fun theAppLanguageComesFirst() {
        assertEquals("tr", subtitleLanguages("tr", turkish).first().first)
        assertEquals(listOf("en", "tr", "sq"), subtitleLanguages("en", Locale.ENGLISH).take(3).map { it.first })
        assertEquals("Türkçe", subtitleLanguageName("tr", turkish))
        assertEquals("German", subtitleLanguageName("de", Locale.ENGLISH))
    }

    @Test
    fun timingIsShownWithItsSign() {
        assertEquals("0", subtitleOffsetLabel(0, turkish))
        assertEquals("+0,25", subtitleOffsetLabel(250, turkish))
        assertEquals("-1", subtitleOffsetLabel(-1_000, turkish))
        assertEquals("+10", subtitleOffsetLabel(10_000, Locale.ENGLISH))
    }
}
