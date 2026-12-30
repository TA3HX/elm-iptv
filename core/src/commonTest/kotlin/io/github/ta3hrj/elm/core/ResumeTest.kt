package io.github.ta3hrj.elm.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ResumeTest {
    private val second = 1_000L
    private val minute = 60 * second

    @Test
    fun theSameRuleForShortAndLongFilms() {
        assertEquals(Resume.KEEP, Resume.of(45 * second, 90 * second))
        assertEquals(Resume.FORGET, Resume.of(85 * second, 90 * second))
        assertEquals(Resume.KEEP, Resume.of(2 * minute, 3 * minute))
        assertEquals(Resume.FORGET, Resume.of(175 * second, 3 * minute))
        assertEquals(Resume.KEEP, Resume.of(40 * minute, 45 * minute))
        assertEquals(Resume.FORGET, Resume.of(42 * minute, 45 * minute))
        assertEquals(Resume.IGNORE, Resume.of(20 * second, 45 * minute))
        // Nobody knows the length: only the player's own end counts.
        assertEquals(Resume.KEEP, Resume.of(40 * minute, 0))
        assertEquals(Resume.FORGET, Resume.of(40 * minute, 0, ended = true))
        assertEquals(Resume.IGNORE, Resume.of(0, 0))
    }
}
