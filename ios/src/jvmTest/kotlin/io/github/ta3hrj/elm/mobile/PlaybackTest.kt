package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.mobile.Playback.State
import io.github.ta3hrj.elm.mobile.VideoEngine.Event
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackTest {
    private val engine = FakeEngine()

    @Test
    fun aDroppedStreamIsOpenedAgain() = runTest {
        val playback = Playback(engine, backgroundScope)
        playback.open("u", "a")
        engine.onEvent(Event.PLAYING)
        assertEquals(State.PLAYING, playback.state)
        engine.onEvent(Event.ENDED)
        assertEquals(State.RECONNECTING, playback.state)
        advanceTimeBy(600)
        assertEquals(2, engine.opened.size)
        engine.onEvent(Event.PLAYING)
        assertEquals(State.PLAYING, playback.state)
    }

    @Test
    fun aStreamThatKeepsFailingIsGivenUpAndCanBeTriedByHand() = runTest {
        val playback = Playback(engine, backgroundScope)
        playback.open("u", "a")
        repeat(5) {
            engine.onEvent(Event.FAILED)
            advanceTimeBy(10_001)
            runCurrent()
        }
        assertEquals(State.FAILED, playback.state)
        assertEquals(5, engine.opened.size)
        advanceTimeBy(100_000)
        assertEquals(5, engine.opened.size)
        playback.togglePause()
        assertEquals(State.OPENING, playback.state)
    }

    @Test
    fun aSilentServerIsNotWaitedForForever() = runTest {
        val playback = Playback(engine, backgroundScope)
        playback.open("u", "a")
        advanceTimeBy(200_000)
        assertEquals(State.FAILED, playback.state)
    }

    @Test
    fun theBackgroundStopsTheStreamAndComingBackOpensIt() = runTest {
        val playback = Playback(engine, backgroundScope)
        playback.open("u", "a")
        engine.onEvent(Event.PLAYING)
        playback.background()
        advanceTimeBy(100_000)
        assertEquals(State.PAUSED, playback.state)
        assertEquals(1, engine.opened.size)
        playback.foreground()
        assertEquals(2, engine.opened.size)
        playback.close()
        playback.background()
        playback.foreground()
        assertEquals(State.IDLE, playback.state)
    }

    @Test
    fun aStreamThatIsClosedAfterClosingDoesNothing() = runTest {
        val playback = Playback(engine, backgroundScope)
        playback.open("u", "a")
        engine.onEvent(Event.FAILED)
        playback.close()
        advanceTimeBy(60_000)
        assertEquals(1, engine.opened.size)
        assertEquals(State.IDLE, playback.state)
    }
}
