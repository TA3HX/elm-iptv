package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.Episode
import io.github.ta3hrj.elm.core.PlaylistSource
import io.github.ta3hrj.elm.core.VodItem
import io.github.ta3hrj.elm.core.VodOrder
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
    val channelOrder: ListOrder = ListOrder.PLAYLIST,
    val groupOrder: ListOrder = ListOrder.PLAYLIST,
    val vodOrder: VodOrder = VodOrder.PLAYLIST,
    /** How old a playlist may get before it is downloaded again; 0 = only by hand. */
    val autoRefreshHours: Int = 12,
    /** 0 small, 1 normal, 2 large. */
    val bufferSize: Int = 1,
    /** Asks "still watching?" after this many hours without a touch; 0 = never. */
    val idleHours: Int = 4,
    /** Positive plays the sound later. */
    val audioDelayMs: Int = 0,
    val resumeLastChannel: Boolean = false,
    /** 0 small … 3 very large; 0 white, 1 yellow; 0 none, 1 see-through, 2 black. */
    val subtitleSize: Int = 1,
    val subtitleColor: Int = 0,
    val subtitleBackground: Int = 1,
    val activeProfileId: Long = Profile.MAIN_ID,
    val askProfileOnStart: Boolean = false,
    /** With a PIN, adult categories that are not hidden open with it. */
    val adultLock: Boolean = true,
    /** Settings ask for the PIN. */
    val protectSettings: Boolean = false,
    val pinSalt: String = "",
    val pinHash: String = "",
    val pinFails: Int = 0,
    val pinLockedUntil: Long = 0,
    val updateCheckedAt: Long = 0,
    /** The new version the user put off, and when. */
    val updateLater: String = "",
    val updateLaterAt: Long = 0,
)

/** Order of channels and categories; the names are also those in backups. */
enum class ListOrder { PLAYLIST, NUMBER, NAME }

/** A programme to be told about a minute before it starts. */
@Serializable
data class Reminder(val id: Long, val playlistId: Long, val streamUrl: String, val channelName: String, val title: String, val start: Long, val stop: Long)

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
    /** Playlist id → the user's own channel lists. */
    val lists: Map<Long, List<OwnList>> = emptyMap(),
    /** The profiles besides the main one, and what belongs to each. */
    val profiles: List<Profile> = emptyList(),
    val profileData: Map<Long, Personal> = emptyMap(),
    /** Playlist id → categories that are hidden or locked. */
    val flags: Map<Long, List<GroupFlag>> = emptyMap(),
    /** Playlist id → hidden stream addresses with the channels' names. */
    val hiddenChannels: Map<Long, Map<String, String>> = emptyMap(),
    /** Playlist id → stream address → guide channel chosen by hand (empty: no guide). */
    val guideLinks: Map<Long, Map<String, String>> = emptyMap(),
    val reminders: List<Reminder> = emptyList(),
    /** The highest id of a removed playlist. */
    val lastId: Long = 0,
) {
    val profile: Profile get() = profiles.firstOrNull { it.id == settings.activeProfileId } ?: Profile.MAIN

    fun personal(profile: Long): Personal =
        if (profile == Profile.MAIN_ID) Personal(favorites, recent, watchlist, progress, lists) else profileData[profile] ?: Personal()

    fun withPersonal(profile: Long, p: Personal): MobileData =
        if (profile == Profile.MAIN_ID) copy(favorites = p.favorites, recent = p.recent, watchlist = p.watchlist, progress = p.progress, lists = p.lists)
        else copy(profileData = profileData + (profile to p))

    fun flagsOf(playlist: Long): List<GroupFlag> = flags[playlist].orEmpty()

    /** Changes one category's flag; one that says nothing any more goes. */
    fun withFlag(playlist: Long, scope: String, name: String, change: (GroupFlag) -> GroupFlag): MobileData {
        val old = flagsOf(playlist)
        val flag = change(old.firstOrNull { it.scope == scope && it.name == name } ?: GroupFlag(scope, name))
        val others = old.filterNot { it.scope == scope && it.name == name }
        return copy(flags = flags + (playlist to if (flag.locked || flag.hidden) others + flag else others))
    }

    /** Never used before, so files of a removed playlist cannot be taken for those of a new one. */
    fun nextId(): Long = maxOf(lastId, playlists.maxOfOrNull { it.id } ?: 0) + 1

    fun without(id: Long) = withPersonal(Profile.MAIN_ID, personal(Profile.MAIN_ID).without(id)).copy(
        lastId = maxOf(lastId, id),
        playlists = playlists.filter { it.id != id },
        profileData = profileData.mapValues { it.value.without(id) },
        flags = flags - id, hiddenChannels = hiddenChannels - id, guideLinks = guideLinks - id,
        reminders = reminders.filter { it.playlistId != id },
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

    /** A notification at [at], also when the app is closed. [done] hears whether the phone allows notifications. */
    fun remind(id: Long, title: String, text: String, at: Long, done: (Boolean) -> Unit)
    fun forgetReminder(id: Long)

    /** Opens another app by its address; [done] hears whether there is one. */
    fun openApp(url: String, done: (Boolean) -> Unit)
}

internal val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    // A choice of a newer version is read as the usual one.
    coerceInputValues = true
}
