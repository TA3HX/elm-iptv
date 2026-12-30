package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.Episode
import io.github.ta3hrj.elm.core.PlaylistSource
import io.github.ta3hrj.elm.core.VodItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A playlist the user added (the same field names as in the desktop app). Logins stay in the app's own storage. */
@Serializable
data class SavedPlaylist(
    val id: Long,
    val name: String,
    /** [TYPE_M3U], [TYPE_XTREAM] or [TYPE_CAMERAS]. */
    val type: String,
    /** The M3U address; for cameras the list itself, as M3U text. */
    val url: String = "",
    val server: String = "",
    val username: String = "",
    val password: String = "",
    val userAgent: String? = null,
    /** Guide addresses typed by the user; empty uses the playlist's own. */
    val guideUrl: String = "",
    val guideShiftMinutes: Int = 0,
    val liveFormat: String = "ts",
    /** Unix milliseconds of the last successful download. */
    val updatedAt: Long = 0,
    /** End of an Xtream subscription as Unix seconds, when the server tells it. */
    val expiresAt: Long? = null,
) {
    val isXtream: Boolean get() = type == TYPE_XTREAM
    val isCameras: Boolean get() = type == TYPE_CAMERAS

    fun source(): PlaylistSource = when (type) {
        TYPE_XTREAM -> xtream()
        TYPE_CAMERAS -> PlaylistSource.Cameras(url)
        else -> PlaylistSource.M3u(url, userAgent?.ifBlank { null })
    }

    fun xtream() = PlaylistSource.Xtream(server, username, password, userAgent?.ifBlank { null }, liveFormat)

    companion object {
        const val TYPE_M3U = "m3u"
        const val TYPE_XTREAM = "xtream"
        const val TYPE_CAMERAS = "cameras"
    }
}

@Serializable
data class MobileSettings(
    /** "system", "tr" or "en". */
    val language: String = "system",
    val activePlaylistId: Long = 0,
    /** Hide categories that look like adult content. */
    val hideAdult: Boolean = true,
    /** Fills the whole screen by cropping the picture's edges. */
    val fillScreen: Boolean = false,
    /** Language code of the subtitles films start with; empty leaves it to the film. */
    val subtitleLanguage: String = "",
)

/** A film or series kept for later (the same fields as in backups). */
@Serializable
data class WatchItem(val kind: String, val providerId: String)

/** Where a film or episode was left. */
@Serializable
data class Progress(val item: VodItem, val episode: Episode? = null, val position: Long, val duration: Long)

@Serializable
data class MobileData(
    val playlists: List<SavedPlaylist> = emptyList(),
    val settings: MobileSettings = MobileSettings(),
    /** Playlist id → favorite stream addresses, newest last. */
    val favorites: Map<Long, List<String>> = emptyMap(),
    /** Playlist id → recently watched stream addresses, newest first. */
    val recent: Map<Long, List<String>> = emptyMap(),
    /** Playlist id → films and series to watch later, newest first. */
    val watchlist: Map<Long, List<WatchItem>> = emptyMap(),
    /** Playlist id → films and episodes begun, newest first. */
    val progress: Map<Long, List<Progress>> = emptyMap(),
    /** The highest id of a removed playlist. */
    val lastId: Long = 0,
) {
    /** Never used before, so files of a removed playlist cannot be taken for those of a new one. */
    fun nextId(): Long = maxOf(lastId, playlists.maxOfOrNull { it.id } ?: 0) + 1

    fun without(id: Long) = copy(
        lastId = maxOf(lastId, id),
        playlists = playlists.filter { it.id != id },
        favorites = favorites - id, recent = recent - id, watchlist = watchlist - id, progress = progress - id,
    )
}

/** Small text files in the app's private folder. */
interface Files {
    fun read(name: String): String?

    /** [replaceable]: can be downloaded again, so it is not part of the phone's own backup. */
    fun write(name: String, text: String, replaceable: Boolean = false)
    fun delete(name: String)
}

/** A recording in the app's folder, which the Files app shows too. */
data class RecordingFile(val name: String, val bytes: Long, val url: String)

/** What the phone itself does for the app. */
interface Device {
    /** Lets the user choose a text file; null when nothing was chosen or it could not be read. */
    fun pickText(done: (String?) -> Unit)

    /** Offers to save or send a text file. */
    fun shareText(name: String, text: String)

    fun recordings(): List<RecordingFile>
    fun deleteRecording(name: String)
    fun shareRecording(name: String)
}

internal val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}
