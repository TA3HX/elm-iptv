package io.github.ta3hrj.elm.mobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.HttpFetcher
import io.github.ta3hrj.elm.core.Lang
import io.github.ta3hrj.elm.core.PlaylistException
import io.github.ta3hrj.elm.core.PlaylistLoader
import io.github.ta3hrj.elm.core.Redact
import io.github.ta3hrj.elm.core.tx
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlin.coroutines.cancellation.CancellationException

/** What is being watched, and the list "next" and "previous" move through. */
data class Watching(val channel: Channel, val list: List<Channel>)

/** Everything behind the screens. Call from the main thread. */
class AppModel(
    private val files: Files,
    http: HttpFetcher,
    val engine: VideoEngine,
    private val scope: CoroutineScope,
    private val background: CoroutineDispatcher = Dispatchers.Default,
    private val now: () -> Long,
) {
    private val loader = PlaylistLoader(http, USER_AGENT)
    private val writing = Mutex()
    private var loading: Job? = null

    var data by mutableStateOf(load())
        private set
    var index by mutableStateOf(ChannelIndex.EMPTY)
        private set

    /** What is being done right now, for the progress line. */
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var watching by mutableStateOf<Watching?>(null)
        private set

    val playback = Playback(engine, scope)

    val playlist: SavedPlaylist? get() = data.playlists.firstOrNull { it.id == data.settings.activePlaylistId } ?: data.playlists.firstOrNull()

    init {
        applyLanguage()
        engine.setFill(data.settings.fillScreen)
        openPlaylist()
    }

    /** Downloads a new playlist and keeps it only when that works; returns what went wrong, or null. */
    suspend fun addPlaylist(draft: SavedPlaylist): String? {
        val saved = draft.copy(id = (data.playlists.maxOfOrNull { it.id } ?: 0) + 1)
        return try {
            val loaded = loader.load(saved.source())
            val fresh = saved.copy(updatedAt = now(), expiresAt = loaded.account?.expiresAt)
            loading?.cancel()
            busy = null
            keepChannels(fresh.id, loaded.channels)
            update { it.copy(playlists = it.playlists + fresh, settings = it.settings.copy(activePlaylistId = fresh.id)) }
            show(loaded.channels)
            null
        } catch (e: PlaylistException) {
            Redact.text(e.message.orEmpty())
        }
    }

    fun selectPlaylist(id: Long) {
        if (id == playlist?.id) return
        update { it.copy(settings = it.settings.copy(activePlaylistId = id)) }
        openPlaylist()
    }

    fun removePlaylist(id: Long) {
        val active = playlist?.id == id
        update {
            it.copy(
                playlists = it.playlists.filter { p -> p.id != id },
                favorites = it.favorites - id,
                recent = it.recent - id,
            )
        }
        scope.launch(background) { writing.withLock { files.delete(cacheName(id)) } }
        if (active) openPlaylist()
    }

    /** Shows the kept channel list at once and downloads a new one when it is old. */
    private fun openPlaylist() {
        loading?.cancel()
        busy = null
        val p = playlist
        index = ChannelIndex.EMPTY
        if (p == null) return
        loading = scope.launch {
            busy = tx("Kanallar açılıyor…", "Opening the channels…")
            val kept = withContext(background) {
                runCatching { files.read(cacheName(p.id))?.let { json.decodeFromString(ListSerializer(CachedChannel.serializer()), it) } }.getOrNull()
            }
            if (kept != null) show(kept.map { it.channel() })
            busy = null
            if (kept == null || now() - p.updatedAt > REFRESH_AFTER_MS) download(p)
        }
    }

    fun refresh() {
        val p = playlist ?: return
        loading?.cancel()
        loading = scope.launch { download(p) }
    }

    private suspend fun download(p: SavedPlaylist) {
        busy = tx("Liste güncelleniyor…", "Updating the playlist…")
        try {
            val loaded = loader.load(p.source())
            keepChannels(p.id, loaded.channels)
            update { d ->
                d.copy(playlists = d.playlists.map { if (it.id == p.id) it.copy(updatedAt = now(), expiresAt = loaded.account?.expiresAt) else it })
            }
            show(loaded.channels)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PlaylistException) {
            message = Redact.text(e.message.orEmpty())
        }
        busy = null
    }

    private suspend fun show(channels: List<Channel>) {
        val hideAdult = data.settings.hideAdult
        index = withContext(background) { ChannelIndex.of(channels, hideAdult) }
    }

    private suspend fun keepChannels(id: Long, channels: List<Channel>) = withContext(background) {
        val text = json.encodeToString(ListSerializer(CachedChannel.serializer()), channels.map(CachedChannel::of))
        // Not kept when the phone is full; the list is downloaded again next time.
        writing.withLock { runCatching { files.write(cacheName(id), text) } }
    }

    // Favorites and recently watched

    fun favorites(): List<Channel> = index.find(data.favorites[playlist?.id].orEmpty())
    fun recent(): List<Channel> = index.find(data.recent[playlist?.id].orEmpty())
    fun isFavorite(channel: Channel): Boolean = channel.streamUrl in data.favorites[playlist?.id].orEmpty()

    fun toggleFavorite(channel: Channel) {
        val id = playlist?.id ?: return
        update {
            val old = it.favorites[id].orEmpty()
            it.copy(favorites = it.favorites + (id to if (channel.streamUrl in old) old - channel.streamUrl else old + channel.streamUrl))
        }
    }

    // Watching

    fun watch(channel: Channel, list: List<Channel>) {
        watching = Watching(channel, list)
        playback.open(channel.streamUrl, userAgent(channel))
        val id = playlist?.id ?: return
        update {
            it.copy(recent = it.recent + (id to (listOf(channel.streamUrl) + (it.recent[id].orEmpty() - channel.streamUrl)).take(RECENT_MAX)))
        }
    }

    /** The next (+1) or previous (−1) channel; goes round at the ends. */
    fun zap(step: Int) {
        val w = watching ?: return
        val at = w.list.indexOfFirst { it.streamUrl == w.channel.streamUrl }
        if (at < 0 || w.list.size < 2) return
        watch(w.list[(at + step).mod(w.list.size)], w.list)
    }

    fun stopWatching() {
        watching = null
        playback.close()
    }

    private fun userAgent(channel: Channel): String = channel.userAgent ?: playlist?.userAgent?.ifBlank { null } ?: USER_AGENT

    // Settings

    fun setLanguage(code: String) {
        update { it.copy(settings = it.settings.copy(language = code)) }
        applyLanguage()
    }

    fun setHideAdult(hide: Boolean) {
        update { it.copy(settings = it.settings.copy(hideAdult = hide)) }
        openPlaylist()
    }

    fun setFillScreen(fill: Boolean) {
        update { it.copy(settings = it.settings.copy(fillScreen = fill)) }
        engine.setFill(fill)
    }

    private fun applyLanguage() = Lang.apply(
        when (data.settings.language) {
            "tr" -> Lang.Choice.TURKISH
            "en" -> Lang.Choice.ENGLISH
            else -> Lang.Choice.SYSTEM
        },
    )

    private fun load(): MobileData {
        val text = files.read(DATA_FILE) ?: return MobileData()
        return runCatching { json.decodeFromString(MobileData.serializer(), text) }.getOrElse {
            // A damaged file is kept beside the new one instead of being lost.
            runCatching { files.write("broken-$DATA_FILE", text) }
            MobileData()
        }
    }

    private fun update(change: (MobileData) -> MobileData) {
        data = change(data)
        scope.launch(background) {
            // The newest state each time, so a slow write can never put back an older one.
            writing.withLock {
                runCatching { files.write(DATA_FILE, json.encodeToString(MobileData.serializer(), data)) }
                    .onFailure { scope.launch { message = tx("Kaydedilemedi. Telefonda yer kalmamış olabilir.", "Could not save. The phone may be full.") } }
            }
        }
    }

    companion object {
        /** What the player sends too: some providers refuse names they do not know. */
        const val USER_AGENT = "VLC/3.0.21 LibVLC/3.0.21"
        const val DATA_FILE = "elm-iptv.json"
        const val RECENT_MAX = 30
        const val REFRESH_AFTER_MS = 12 * 3_600_000L

        fun cacheName(id: Long) = "channels-$id.json"
    }
}
