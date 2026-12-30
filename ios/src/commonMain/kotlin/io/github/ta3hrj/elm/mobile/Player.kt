package io.github.ta3hrj.elm.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class Track(val id: Int, val name: String, val selected: Boolean)

/** What plays the video: VLC in the app, a stand-in in the tests. */
interface VideoEngine {
    /** Called on the main thread. */
    var onEvent: (Event) -> Unit

    fun open(url: String, userAgent: String)
    fun close()
    fun setPaused(paused: Boolean)
    fun audioTracks(): List<Track>
    fun subtitleTracks(): List<Track>
    fun selectAudio(id: Int)
    fun selectSubtitle(id: Int)
    fun setFill(fill: Boolean)

    @Composable
    fun Surface(modifier: Modifier)

    enum class Event { PLAYING, ENDED, FAILED }
}

/** Playing one live channel: a dropped or refused stream is opened again a few times before giving up. */
class Playback(private val engine: VideoEngine, private val scope: CoroutineScope) {
    enum class State { IDLE, OPENING, PLAYING, PAUSED, RECONNECTING, FAILED }

    var state by mutableStateOf(State.IDLE)
        private set

    private var url = ""
    private var userAgent = ""
    private var attempt = 0
    private var pending: Job? = null

    init {
        engine.onEvent = ::onEvent
    }

    fun open(url: String, userAgent: String) {
        this.url = url
        this.userAgent = userAgent
        attempt = 0
        start(State.OPENING)
    }

    fun close() {
        pending?.cancel()
        state = State.IDLE
        engine.close()
    }

    /** A live stream cannot wait: going on after a pause opens it again, at the live moment. */
    fun togglePause() {
        when (state) {
            State.PLAYING -> {
                pending?.cancel()
                state = State.PAUSED
                engine.setPaused(true)
            }
            State.PAUSED, State.FAILED -> {
                attempt = 0
                start(State.OPENING)
            }
            else -> Unit
        }
    }

    /** The app went to the background: no picture is shown, so nothing is downloaded either. */
    fun background() {
        if (state != State.IDLE && state != State.FAILED) {
            pending?.cancel()
            engine.close()
            state = State.PAUSED
        }
    }

    fun foreground() {
        if (state == State.PAUSED) togglePause()
    }

    private fun start(next: State) {
        pending?.cancel()
        state = next
        engine.open(url, userAgent)
        // A server that accepts the connection but never sends a picture counts as a failure too.
        pending = scope.launch {
            delay(START_TIMEOUT_MS)
            retry()
        }
    }

    private fun onEvent(event: VideoEngine.Event) {
        if (state != State.OPENING && state != State.RECONNECTING && state != State.PLAYING) return
        when (event) {
            VideoEngine.Event.PLAYING -> {
                state = State.PLAYING
                pending?.cancel()
                // Only a stream that lasts earns new attempts; one that keeps closing gives up.
                pending = scope.launch {
                    delay(STABLE_MS)
                    attempt = 0
                }
            }
            VideoEngine.Event.ENDED, VideoEngine.Event.FAILED -> retry()
        }
    }

    private fun retry() {
        pending?.cancel()
        if (attempt >= DELAYS_MS.size) {
            state = State.FAILED
            engine.close()
            return
        }
        val wait = DELAYS_MS[attempt++]
        state = State.RECONNECTING
        engine.close()
        pending = scope.launch {
            delay(wait)
            start(State.RECONNECTING)
        }
    }

    companion object {
        val DELAYS_MS = listOf(500L, 2_000L, 5_000L, 10_000L)
        const val START_TIMEOUT_MS = 20_000L
        const val STABLE_MS = 30_000L
    }
}
