package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.PlaylistSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A playlist the user added (the same field names as in the desktop app). Logins stay in the app's own storage. */
@Serializable
data class SavedPlaylist(
    val id: Long,
    val name: String,
    /** [TYPE_M3U] or [TYPE_XTREAM]. */
    val type: String,
    val url: String = "",
    val server: String = "",
    val username: String = "",
    val password: String = "",
    val userAgent: String? = null,
    /** Unix milliseconds of the last successful download. */
    val updatedAt: Long = 0,
    /** End of an Xtream subscription as Unix seconds, when the server tells it. */
    val expiresAt: Long? = null,
) {
    fun source(): PlaylistSource =
        if (type == TYPE_XTREAM) PlaylistSource.Xtream(server, username, password, userAgent?.ifBlank { null })
        else PlaylistSource.M3u(url, userAgent?.ifBlank { null })

    companion object {
        const val TYPE_M3U = "m3u"
        const val TYPE_XTREAM = "xtream"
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
)

@Serializable
data class MobileData(
    val playlists: List<SavedPlaylist> = emptyList(),
    val settings: MobileSettings = MobileSettings(),
    /** Playlist id → favorite stream addresses, newest last. */
    val favorites: Map<Long, List<String>> = emptyMap(),
    /** Playlist id → recently watched stream addresses, newest first. */
    val recent: Map<Long, List<String>> = emptyMap(),
)

/** A channel as kept on the phone, so the list is there at once when the app opens. */
@Serializable
data class CachedChannel(
    val name: String,
    val group: String,
    val url: String,
    val logo: String? = null,
    val userAgent: String? = null,
    val number: Int? = null,
) {
    fun channel() = Channel(name = name, group = group, streamUrl = url, logo = logo, userAgent = userAgent, number = number)

    companion object {
        fun of(c: Channel) = CachedChannel(c.name, c.group, c.streamUrl, c.logo, c.userAgent, c.number)
    }
}

/** Small text files in the app's private folder. */
interface Files {
    fun read(name: String): String?
    fun write(name: String, text: String)
    fun delete(name: String)
}

internal val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}
