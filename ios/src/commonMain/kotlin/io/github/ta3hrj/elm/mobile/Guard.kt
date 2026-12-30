package io.github.ta3hrj.elm.mobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Ends playing by itself: when the sleep timer runs out, or when nobody answers "still watching?". */
class Guard(private val scope: CoroutineScope, private val now: () -> Long, private val idleMs: () -> Long, private val stop: () -> Unit) {
    /** When the sleep timer ends. */
    var sleepAt by mutableStateOf<Long?>(null)
        private set

    /** The question is on the screen. */
    var asking by mutableStateOf(false)
        private set

    private var idle: Job? = null
    private var sleep: Job? = null

    /** Something is played, or the user touched the screen. */
    fun touch() {
        asking = false
        idle?.cancel()
        val wait = idleMs()
        if (wait <= 0) return
        idle = scope.launch {
            delay(wait)
            asking = true
            delay(ANSWER_MS)
            stop()
        }
    }

    fun sleepIn(minutes: Int?) {
        sleep?.cancel()
        sleepAt = minutes?.let { now() + it * 60_000L }
        if (minutes != null) sleep = scope.launch {
            delay(minutes * 60_000L)
            stop()
        }
    }

    fun end() {
        idle?.cancel()
        asking = false
        sleepIn(null)
    }

    companion object {
        const val ANSWER_MS = 120_000L
        val SLEEP_MINUTES = listOf(15, 30, 45, 60, 90, 120)
    }
}
