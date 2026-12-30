package io.github.ta3hrj.elm.desktop.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ta3hrj.elm.core.OnlineSubtitles
import io.github.ta3hrj.elm.core.SavedSubtitle
import io.github.ta3hrj.elm.core.SubtitleText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The downloaded subtitle of the film on screen. VLC draws it like any subtitle of its own: the file is
 * added to the running film, so the stream is not opened again.
 */
class FilmSubtitles(
    private val service: OnlineSubtitles,
    private val player: VideoPlayer,
    /** The film or episode the subtitle is kept for. */
    private val key: String,
    /** Where the file for VLC goes; only used while the film plays. */
    private val folder: File,
    private val scope: CoroutineScope,
) {
    var current by mutableStateOf<SavedSubtitle?>(null)
        private set
    /** Every file added to this film; VLC cannot take one out again, so the menu leaves them out. */
    private val added = HashSet<Int>()
    private var track: Int? = null
    private var files = 0
    private var job: Job? = null
    private var restored = false

    /** VLC's subtitle tracks without the added files. */
    fun ownTracks(): List<Track> = player.subtitleTracks().filter { it.id !in added }

    /** Brings back what was downloaded for this film before; called when it starts to play. */
    fun restore() {
        if (restored) return
        restored = true
        job = scope.launch {
            val saved = service.saved(key) ?: return@launch
            // VLC finds the film's own tracks in the first moments; the added one must be told apart from them.
            delay(1_500)
            current = saved
            if (saved.enabled) show(saved)
        }
    }

    /** Returns false when [subtitle] has no lines that can be read. */
    suspend fun use(subtitle: SavedSubtitle): Boolean {
        if (withContext(Dispatchers.Default) { SubtitleText.parse(subtitle.text).cues.isEmpty() }) return false
        job?.cancel()
        restored = true
        track = null
        keep(subtitle)
        show(subtitle)
        return true
    }

    fun turnOn() {
        val on = current?.copy(enabled = true) ?: return
        keep(on)
        job?.cancel()
        job = scope.launch { show(on) }
    }

    /** One of the film's own tracks (or none, −1) instead. */
    fun chooseOwn(id: Int) {
        job?.cancel()
        current?.takeIf { it.enabled }?.let { keep(it.copy(enabled = false)) }
        player.setSubtitleDelay(0)
        player.setSubtitleTrack(id)
    }

    fun shift(byMs: Long) = setOffset((current?.offsetMs ?: 0) + byMs)

    fun setOffset(ms: Long) {
        val moved = current?.copy(offsetMs = ms.coerceIn(-MAX_SHIFT_MS, MAX_SHIFT_MS)) ?: return
        keep(moved)
        if (moved.enabled) player.setSubtitleDelay(moved.offsetMs)
    }

    fun close() {
        job?.cancel()
        folder.listFiles().orEmpty().filter { it.name.startsWith(PREFIX) }.forEach { it.delete() }
    }

    private fun keep(subtitle: SavedSubtitle) {
        current = subtitle
        scope.launch { service.save(key, subtitle) }
    }

    private suspend fun show(subtitle: SavedSubtitle) {
        val known = track
        if (known != null) {
            player.setSubtitleTrack(known)
        } else {
            val file = withContext(Dispatchers.IO) {
                folder.mkdirs()
                File(folder, "$PREFIX${files++}.srt").apply { writeText(SubtitleText.parse(subtitle.text).toSrt()) }
            }
            val before = player.subtitleTracks().mapTo(HashSet()) { it.id }
            player.addSubtitleFile(file)
            // VLC reads the file in its own time.
            repeat(40) {
                delay(100)
                val id = player.subtitleTracks().firstOrNull { it.id !in before }?.id ?: return@repeat
                added += id
                track = id
                player.setSubtitleTrack(id)
                player.setSubtitleDelay(subtitle.offsetMs)
                return
            }
            return
        }
        player.setSubtitleDelay(subtitle.offsetMs)
    }

    private companion object {
        const val PREFIX = "elm-subtitle-"
        const val MAX_SHIFT_MS = 120_000L
    }
}
