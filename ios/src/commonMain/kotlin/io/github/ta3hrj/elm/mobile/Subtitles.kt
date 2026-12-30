package io.github.ta3hrj.elm.mobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ta3hrj.elm.core.OnlineSubtitles
import io.github.ta3hrj.elm.core.SavedSubtitle
import io.github.ta3hrj.elm.core.SearchText
import io.github.ta3hrj.elm.core.SubtitleAccountStore
import io.github.ta3hrj.elm.core.SubtitleFiles
import io.github.ta3hrj.elm.core.SubtitleQuery
import io.github.ta3hrj.elm.core.SubtitleText
import io.github.ta3hrj.elm.core.languageName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** Subtitles of the film on screen: its own tracks, or a downloaded one the app draws itself. */
class FilmSubtitles(
    private val service: OnlineSubtitles,
    private val engine: VideoEngine,
    private val key: String,
    val query: SubtitleQuery,
    private val language: String,
    private val scope: CoroutineScope,
    private val background: CoroutineDispatcher,
) {
    var current by mutableStateOf<SavedSubtitle?>(null)
        private set
    private var text by mutableStateOf<SubtitleText?>(null)
    private var job: Job? = null

    /** The track the user (or the setting) chose, for when the stream is opened again. */
    private var chosen: Int? = null

    /** The downloaded lines at [position]. */
    fun lines(position: Long): String {
        val subtitle = current?.takeIf { it.enabled } ?: return ""
        return text?.at(position - subtitle.offsetMs)?.joinToString("\n") { it.text }.orEmpty()
    }

    /** VLC finds the film's tracks in the first moments; then what was used before comes back, or the usual language. */
    fun onPlaying() {
        job?.cancel()
        job = scope.launch {
            val saved = current ?: service.saved(key)?.takeIf { read(it) }?.also { current = it }
            delay(TRACKS_AFTER_MS)
            when {
                saved?.enabled == true -> engine.selectSubtitle(VideoEngine.NO_SUBTITLE)
                chosen != null -> engine.selectSubtitle(chosen!!)
                language.isNotEmpty() -> matching(engine.subtitleTracks(), language)?.let { engine.selectSubtitle(it.id) }
            }
        }
    }

    /** Returns false when [subtitle] has no lines that can be read. */
    suspend fun use(subtitle: SavedSubtitle): Boolean {
        if (!read(subtitle)) return false
        keep(subtitle.copy(enabled = true))
        engine.selectSubtitle(VideoEngine.NO_SUBTITLE)
        return true
    }

    fun turnOn() {
        keep((current ?: return).copy(enabled = true))
        engine.selectSubtitle(VideoEngine.NO_SUBTITLE)
    }

    /** One of the film's own tracks, or none. */
    fun choose(track: Int) {
        chosen = track
        current?.takeIf { it.enabled }?.let { keep(it.copy(enabled = false)) }
        engine.selectSubtitle(track)
    }

    fun shift(byMs: Long) {
        val subtitle = current ?: return
        keep(subtitle.copy(offsetMs = (subtitle.offsetMs + byMs).coerceIn(-MAX_SHIFT_MS, MAX_SHIFT_MS)))
    }

    fun close() {
        job?.cancel()
    }

    private suspend fun read(subtitle: SavedSubtitle): Boolean {
        val parsed = withContext(background) { SubtitleText.parse(subtitle.text) }
        if (parsed.cues.isEmpty()) return false
        text = parsed
        return true
    }

    private fun keep(subtitle: SavedSubtitle) {
        current = subtitle
        scope.launch { service.save(key, subtitle) }
    }

    companion object {
        private const val TRACKS_AFTER_MS = 1_500L
        private const val MAX_SHIFT_MS = 120_000L

        /** VLC names tracks like "Track 1 - [Turkish]" or by the file's own title. */
        internal fun matching(tracks: List<Track>, language: String): Track? {
            val names = listOf(languageName(language, english = true), languageName(language, english = false)).map(SearchText::normalize)
            val hits = tracks.filter { track -> track.id >= 0 && SearchText.normalize(track.name).let { name -> names.any { it in name } } }
            // "Forced" tracks only hold the foreign speech.
            return hits.firstOrNull { !it.name.contains("forced", ignoreCase = true) } ?: hits.firstOrNull()
        }
    }
}

/** Downloaded subtitles as files; the oldest go when there are too many. */
internal class KeptSubtitles(private val files: Files, private val background: CoroutineDispatcher) : SubtitleFiles {
    override suspend fun read(name: String): String? = withContext(background) { files.read(PREFIX + name) }

    override suspend fun write(name: String, text: String) = withContext(background) {
        files.write(PREFIX + name, text)
        val names = runCatching { json.decodeFromString(LIST, files.read(ORDER)!!) }.getOrDefault(emptyList())
        val newest = listOf(name) + (names - name)
        newest.drop(KEEP).forEach { files.delete(PREFIX + it) }
        files.write(ORDER, json.encodeToString(LIST, newest.take(KEEP)))
    }

    private companion object {
        const val PREFIX = "subtitle-"
        const val ORDER = "subtitles.json"
        const val KEEP = 100
        val LIST = ListSerializer(String.serializer())
    }
}

/** The OpenSubtitles login; it is not part of backups. */
internal class SubtitleAccount(private val files: Files) : SubtitleAccountStore {
    private var values: Map<String, String> = runCatching { json.decodeFromString(MAP, files.read(FILE)!!) }.getOrDefault(emptyMap())

    override fun get(key: String): String? = values[key]

    override fun put(values: Map<String, String?>) {
        val next = this.values.toMutableMap()
        for ((key, value) in values) if (value == null) next.remove(key) else next[key] = value
        this.values = next
        runCatching { if (next.isEmpty()) files.delete(FILE) else files.write(FILE, json.encodeToString(MAP, next)) }
    }

    private companion object {
        const val FILE = "opensubtitles.json"
        val MAP = MapSerializer(String.serializer(), String.serializer())
    }
}
