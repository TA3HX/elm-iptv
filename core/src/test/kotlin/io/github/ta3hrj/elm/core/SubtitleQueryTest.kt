package io.github.ta3hrj.elm.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleQueryTest {
    private fun name(title: String) = SubtitleQuery.parse(title).name

    @Test
    fun removesProviderMarks() {
        assertEquals(SubtitleQuery("The Matrix", 1999), SubtitleQuery.parse("TR | The Matrix (1999) 4K"))
        assertEquals("Yahşi Batı", name("[TR] Yahşi Batı [1080p] Dublaj"))
        assertEquals("Dune", name("4K-TR - Dune"))
        assertEquals("Dune", name("EN: Dune UHD"))
        assertEquals("The Matrix 1999", name("The.Matrix.1999.1080p.BluRay.x264"))
    }

    @Test
    fun keepsRealTitles() {
        for (title in listOf("1917", "Blade Runner 2049", "(500) Days of Summer", "[REC]", "IT: Chapter Two", "Se7en", "Spider-Man: No Way Home", "Up", "Dual")) {
            assertEquals(title, name(title))
        }
    }

    @Test
    fun readsWhatThePlayerShows() {
        assertEquals(SubtitleQuery("Dune", 2021), SubtitleQuery.of("Dune", "Film · 2021"))
        assertEquals(SubtitleQuery("Dark", season = 1, episode = 2), SubtitleQuery.of("Lies", "TR | Dark (2017) · S1 B2"))
        assertEquals(SubtitleQuery("Dark", season = 1, episode = 2), SubtitleQuery.of("Lies", "Dark · S1 E2"))
        assertEquals(SubtitleQuery("Dark", season = 1, episode = 12), SubtitleQuery.parse("Dark S01E12 Finale"))
        assertEquals("Dark S01E02", SubtitleQuery.of("Lies", "Dark · S1 E2").label)
    }
}
