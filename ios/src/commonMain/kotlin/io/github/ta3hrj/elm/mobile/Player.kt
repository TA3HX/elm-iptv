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

    fun open(url: String, userAgent: String, startMs: Long)
    fun close()
    fun setPaused(paused: Boolean)

    /** Milliseconds; 0 while it is not known. */
    fun position(): Long
    fun duration(): Long
    fun seek(ms: Long)
    fun audioTracks(): List<Track>
    fun subtitleTracks(): List<Track>
    fun selectAudio(id: Int)
    fun selectSubtitle(id: Int)
    fun setFill(fill: Boolean)
    fun setRate(rate: Float)

    /** Positive plays the sound later. */
    fun setAudioDelay(ms: Int)
    fun setMuted(muted: Boolean)

    /** How much is loaded ahead; for streams opened from now on. */
    fun setBuffer(ms: Int)

    /** Writes the running stream to a file called [name]; it ends with [stopRecording] or when the stream closes. */
    fun startRecording(name: String): Boolean
    fun stopRecording()

    /** What the running recording has written so far. */
    fun recordedBytes(): Long

    /** Called on the main thread once for every started recording, after it ended: whether its file was really kept. */
    var onRecorded: (Boolean) -> Unit

    @Composable
    fun Surface(modifier: Modifier)

    enum class Event { PLAYING, ENDED, FAILED }

    companion object {
        const val NO_SUBTITLE = -1
    }
}

/**
 * Playing one stream. A dropped or refused one is opened again a few times before giving up: a live channel at the
 * live moment, a film where it stopped.
 */
class Playback(private val engine: VideoEngine, private val scope: CoroutineScope) {
    enum class State { IDLE, OPENING, PLAYING, PAUSED, RECONNECTING, FAILED, ENDED }

    var state by mutableStateOf(State.IDLE)
        private set

    /** Films only. */
    var position by mutableStateOf(0L)
        private set
    var duration by mutableStateOf(0L)
        private set

    /** The picture of the current stream has started (again, after a break). */
    var onPlaying: () -> Unit = {}

    /** The film was seen to its end; not called when it only stopped. */
    var onEnded: () -> Unit = {}

    /** Given up after several attempts. */
    var onFailed: () -> Unit = {}

    /** [State.ENDED] at the known end of the film. */
    var finished = false
        private set

    /** Where the stream was opened. */
    private var openedAt = 0L

    private var url = ""
    val address: String? get() = url.ifEmpty { null }
    private var userAgent = ""
    private var film = false
    private var attempt = 0
    private var pending: Job? = null
    private var clock: Job? = null

    /** Paused with its stream closed, because the app went to the background. */
    private var away = false

    init {
        engine.onEvent = ::onEvent
    }

    /** [length] is known beforehand for a programme from the archive; VLC cannot always tell it. */
    fun open(url: String, userAgent: String, film: Boolean = false, startMs: Long = 0, length: Long = 0) {
        this.url = url
        this.userAgent = userAgent
        this.film = film
        position = startMs
        duration = length
        attempt = 0
        start(State.OPENING)
    }

    fun close() {
        stop()
        state = State.IDLE
    }

    /** A live stream cannot wait: going on after a pause opens it again, at the live moment. */
    fun togglePause() {
        when (state) {
            State.PLAYING -> {
                pending?.cancel()
                clock?.cancel()
                state = State.PAUSED
                engine.setPaused(true)
            }
            State.PAUSED -> if (film && !away) {
                state = State.PLAYING
                engine.setPaused(false)
                follow()
            } else {
                again()
            }
            State.FAILED -> again()
            State.ENDED -> {
                // One that stopped without a known end goes on there, unless there was nothing left.
                if (finished || position - openedAt < 1_000) position = 0
                again()
            }
            else -> Unit
        }
    }

    fun seek(ms: Long) {
        if (!film || (state != State.PLAYING && state != State.PAUSED)) return
        position = ms.coerceIn(0, if (duration > 0) duration else Long.MAX_VALUE)
        if (!away) engine.seek(position)
    }

    /** The app went to the background: no picture is shown, so nothing is downloaded either. */
    fun background() {
        if (state == State.IDLE || state == State.FAILED || state == State.ENDED) return
        wasPlaying = state != State.PAUSED
        stop()
        away = true
        state = State.PAUSED
    }

    private var wasPlaying = false

    /** A film that was paused before stays paused. */
    fun foreground() {
        if (state == State.PAUSED && away && (wasPlaying || !film)) again()
    }

    private fun again() {
        attempt = 0
        start(State.OPENING)
    }

    private fun stop() {
        pending?.cancel()
        clock?.cancel()
        away = false
        engine.close()
    }

    private fun start(next: State) {
        pending?.cancel()
        clock?.cancel()
        away = false
        finished = false
        openedAt = position
        state = next
        engine.open(url, userAgent, if (film) position else 0)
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
                if (film) follow()
                onPlaying()
            }
            VideoEngine.Event.ENDED -> when {
                !film || position <= 0 -> retry()
                // Nobody knows its length: it may be over or cut off, so nothing else starts by itself.
                duration <= 0 -> {
                    stop()
                    state = State.ENDED
                }
                duration - position < END_MARGIN_MS -> {
                    stop()
                    finished = true
                    state = State.ENDED
                    onEnded()
                }
                else -> retry()
            }
            VideoEngine.Event.FAILED -> retry()
        }
    }

    private fun follow() {
        clock?.cancel()
        clock = scope.launch {
            while (true) {
                engine.position().takeIf { it > 0 }?.let { position = it }
                engine.duration().takeIf { it > 0 }?.let { duration = it }
                delay(TICK_MS)
            }
        }
    }

    private fun retry() {
        val tried = attempt
        stop()
        if (tried >= DELAYS_MS.size) {
            state = State.FAILED
            onFailed()
            return
        }
        attempt++
        state = State.RECONNECTING
        pending = scope.launch {
            delay(DELAYS_MS[tried])
            start(State.RECONNECTING)
        }
    }

    companion object {
        val DELAYS_MS = listOf(500L, 2_000L, 5_000L, 10_000L)
        const val START_TIMEOUT_MS = 20_000L
        const val STABLE_MS = 30_000L
        const val TICK_MS = 250L
        private const val END_MARGIN_MS = 30_000L
    }
}
