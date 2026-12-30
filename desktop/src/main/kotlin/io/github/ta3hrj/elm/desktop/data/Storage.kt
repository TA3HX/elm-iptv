package io.github.ta3hrj.elm.desktop.data

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import io.github.ta3hrj.elm.core.PlaylistSource
import io.github.ta3hrj.elm.core.SubtitleAccountStore
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** A playlist the user added. Logins stay on this computer, in a file only the user can read. */
@Serializable
data class SavedPlaylist(
    val id: Long,
    val name: String,
    /** [TYPE_M3U], [TYPE_XTREAM] or [TYPE_CAMERAS]. */
    val type: String,
    /** M3U: address or local file path. Cameras: the cameras as M3U text (see Cameras in core). */
    val url: String = "",
    val server: String = "",
    val username: String = "",
    val password: String = "",
    val userAgent: String? = null,
    /** A guide (XMLTV) address of the user's own; empty uses what the playlist announces. */
    val guideUrl: String = "",
    /** Xtream live format: "ts" or "m3u8". */
    val liveFormat: String = "ts",
    /** Moves the guide's times, for providers whose guide is in another time zone (±12 h, 30 min steps). */
    val guideShiftMinutes: Int = 0,
) {
    val isXtream: Boolean get() = type == TYPE_XTREAM
    val isCameras: Boolean get() = type == TYPE_CAMERAS

    fun source(): PlaylistSource = when {
        isXtream -> PlaylistSource.Xtream(server, username, password, userAgent?.ifBlank { null }, liveFormat)
        isCameras -> PlaylistSource.Cameras(url)
        else -> PlaylistSource.M3u(url, userAgent?.ifBlank { null })
    }

    companion object {
        const val TYPE_M3U = "m3u"
        const val TYPE_XTREAM = "xtream"
        const val TYPE_CAMERAS = "cameras"
    }
}

@Serializable
data class DesktopSettings(
    /** "system", "tr" or "en". */
    val language: String = "system",
    val activePlaylistId: Long = 0,
    val volume: Int = 80,
    /** VLC network cache in milliseconds: more rides out a weak connection, less starts faster. */
    val networkCacheMs: Int = 3_000,
    /** Let VLC use the graphics card for decoding. */
    val hardwareDecoding: Boolean = true,
    /** Hide categories that look like adult content. */
    val hideAdult: Boolean = true,
    /** How the picture fills the player: "fit", "fill" (cropped to the window) or "stretch". */
    val pictureMode: String = "fit",
    /** Sound later (+) or earlier (−) than the picture, in milliseconds, for every channel (lip sync). */
    val audioDelayMs: Int = 0,
    /** "Are you still there?" after this many hours without a key or the mouse; 0 = never. */
    val idleHours: Int = 4,
    /** Channel order in categories and "All channels": "list" (as the playlist has it), "number" or "name". */
    val channelSort: String = SORT_LIST,
    /** Category order: "list" or "name". */
    val groupSort: String = SORT_LIST,
    /** Ask the update server once a day whether a newer version is out. */
    val checkUpdates: Boolean = true,
    val updateCheckedAt: Long = 0,
    /** "Later" on the new-version notice: that version is not shown again for a few days. */
    val updatePostponedVersion: String = "",
    val updatePostponedAt: Long = 0,
    /** Parental PIN: only a salted SHA-256 hash is kept (the same as on the TV, so a backup's PIN works here). */
    val pinSalt: String = "",
    val pinHash: String = "",
    val pinFails: Int = 0,
    val pinLockedUntil: Long = 0,
    /** Adult categories open only with the PIN (when they are not hidden). */
    val adultLock: Boolean = true,
    /** Settings and playlists open only with the PIN. */
    val protectSettings: Boolean = false,
    /** Folder for recordings; empty = Videos/ELM IPTV in the home folder. */
    val recordingsDir: String = "",
    /** Films with subtitles in this language start with them; empty = as the stream says. */
    val subtitleLanguage: String = "",
    val activeProfileId: Long = Profile.MAIN_ID,
    /** Asks which profile when the app starts (only when there is more than one). */
    val askProfileOnStart: Boolean = false,
    /** Opens the last watched channel when the app starts. */
    val resumeLastChannel: Boolean = false,
    /** How old a playlist may get before it is downloaded again; 0 = only by hand. */
    val autoRefreshHours: Int = 12,
    /** Order of films and series in a category, a [io.github.ta3hrj.elm.core.VodOrder] name. */
    val vodOrder: String = "PLAYLIST",
    /** The look of subtitles, as on the TV: 0 small … 3 very large; 0 white, 1 yellow; 0 none, 1 see-through, 2 black. */
    val subtitleSize: Int = 1,
    val subtitleColor: Int = 0,
    val subtitleBackground: Int = 0,
    /** Another player on this computer that films and channels can be opened with; empty = the VLC found here. */
    val externalPlayer: String = "",
) {
    companion object {
        const val SORT_LIST = "list"
        const val SORT_NUMBER = "number"
        const val SORT_NAME = "name"
    }
}

/** A channel list the user made ("Sport", "News"…) besides the favorites: stream addresses in their order. */
@Serializable
data class OwnList(val name: String, val channels: List<String> = emptyList())

/** A film or series to watch later: [kind] "movie" or "series", as in the TV's backup. */
@Serializable
data class WatchItem(val kind: String, val providerId: String)

/** A hidden or locked category of films or series ([scope] "movie" or "series", as in backups). */
@Serializable
data class VodFlag(val scope: String, val name: String, val locked: Boolean = false, val hidden: Boolean = false)

/** Everything the user chose, in one small file. Channel lists and the guide are caches beside it. */
@Serializable
data class AppData(
    val playlists: List<SavedPlaylist> = emptyList(),
    val settings: DesktopSettings = DesktopSettings(),
    /** Playlist id → favorite stream addresses, in the user's order. */
    val favorites: Map<Long, List<String>> = emptyMap(),
    /** Playlist id → recently watched stream addresses, newest first. */
    val recent: Map<Long, List<String>> = emptyMap(),
    /** Film / episode address → position in milliseconds, to continue where it stopped. */
    val resume: Map<String, Long> = emptyMap(),
    /** Playlist id → stream addresses of channels the user hid. */
    val hiddenChannels: Map<Long, List<String>> = emptyMap(),
    /** Playlist id → categories the user hid. */
    val hiddenGroups: Map<Long, List<String>> = emptyMap(),
    /** Playlist id → categories that open only with the PIN. */
    val lockedGroups: Map<Long, List<String>> = emptyMap(),
    /** Playlist id → the user's own channel lists. */
    val lists: Map<Long, List<OwnList>> = emptyMap(),
    /** Playlist id → films and series to watch later, newest first. */
    val watchlist: Map<Long, List<WatchItem>> = emptyMap(),
    /** Playlist id → stream address → guide channel chosen by hand (empty = no guide for that channel). */
    val guideLinks: Map<Long, Map<String, String>> = emptyMap(),
    val reminders: List<Reminder> = emptyList(),
    val recordings: List<Recording> = emptyList(),
    /** "Record every episode": applied whenever the guide loads. */
    val recordRules: List<RecordRule> = emptyList(),
    /** Playlist id → hidden and locked categories of films and series. */
    val vodFlags: Map<Long, List<VodFlag>> = emptyMap(),
    /** Playlist id → films and series being watched, newest first. */
    val watching: Map<Long, List<WatchItem>> = emptyMap(),
    /** Profiles besides the main one, and what belongs to each of them. */
    val profiles: List<Profile> = emptyList(),
    val profileData: Map<Long, Personal> = emptyMap(),
) {
    /** What belongs to the profile [id]; the main profile's things are the fields above. */
    fun personal(id: Long): Personal =
        if (id == Profile.MAIN_ID) Personal(favorites, recent, lists, watchlist, resume, watching) else profileData[id] ?: Personal()

    fun withPersonal(id: Long, p: Personal): AppData =
        if (id == Profile.MAIN_ID) copy(favorites = p.favorites, recent = p.recent, lists = p.lists, watchlist = p.watchlist, resume = p.resume, watching = p.watching)
        else copy(profileData = profileData + (id to p))

    fun vodFlagsOf(playlistId: Long): List<VodFlag> = vodFlags[playlistId].orEmpty()

    /** Adds [f] to what is set for its category; a category with nothing set is forgotten. */
    fun withVodFlag(playlistId: Long, f: VodFlag): AppData {
        val others = vodFlagsOf(playlistId).filterNot { it.scope == f.scope && it.name == f.name }
        return copy(vodFlags = vodFlags + (playlistId to if (f.locked || f.hidden) others + f else others))
    }

    fun lockedGroupsOf(playlistId: Long): List<String> = lockedGroups[playlistId].orEmpty()
    fun listsOf(playlistId: Long): List<OwnList> = lists[playlistId].orEmpty()
    fun watchlistOf(playlistId: Long): List<WatchItem> = watchlist[playlistId].orEmpty()
    fun guideLinksOf(playlistId: Long): Map<String, String> = guideLinks[playlistId].orEmpty()

    fun hiddenChannelsOf(playlistId: Long): List<String> = hiddenChannels[playlistId].orEmpty()
    fun hiddenGroupsOf(playlistId: Long): List<String> = hiddenGroups[playlistId].orEmpty()

    fun favoritesOf(playlistId: Long): List<String> = favorites[playlistId].orEmpty()
    fun recentOf(playlistId: Long): List<String> = recent[playlistId].orEmpty()
}

/**
 * Files of the desktop app: `%APPDATA%\ELM IPTV` on Windows, `$XDG_CONFIG_HOME/elm-iptv` (usually
 * `~/.config/elm-iptv`) on Linux; caches under `cache/`.
 */
class Storage(val dir: File) {
    val cacheDir: File = File(dir, "cache")
    private val dataFile = File(dir, "elm-iptv.json")

    init {
        dir.mkdirs()
        cacheDir.mkdirs()
        ownerOnly(dir)
    }

    fun load(): AppData = runCatching {
        if (!dataFile.isFile) AppData() else json.decodeFromString(AppData.serializer(), dataFile.readText())
    }.getOrElse {
        // A damaged file is kept for inspection and the app starts empty instead of not at all.
        runCatching { dataFile.copyTo(File(dir, "elm-iptv.broken.json"), overwrite = true) }
        AppData()
    }

    @Synchronized
    fun save(data: AppData) = writeAtomically(dataFile, json.encodeToString(AppData.serializer(), data).toByteArray())

    @OptIn(ExperimentalSerializationApi::class)
    fun <T> writeCache(name: String, serializer: KSerializer<T>, value: T) {
        // Straight into the compressed form: a guide's text can be a hundred megabytes.
        val bytes = java.io.ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).buffered().use { json.encodeToStream(serializer, value, it) }
        }.toByteArray()
        writeAtomically(File(cacheDir, name), bytes)
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun <T> readCache(name: String, serializer: KSerializer<T>): T? {
        val file = File(cacheDir, name)
        if (!file.isFile) return null
        return runCatching {
            GZIPInputStream(file.inputStream().buffered()).use { json.decodeFromStream(serializer, it) }
        }.getOrNull()
    }

    fun cacheAge(name: String, now: Long = System.currentTimeMillis()): Long? =
        File(cacheDir, name).takeIf { it.isFile }?.let { now - it.lastModified() }

    fun deleteCaches(prefix: String) {
        cacheDir.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
    }

    /** Unexpected errors, newest last; only on this computer, for the user to send if they want to. */
    val errorLog: File = File(dir, "errors.txt")

    /** Adds [text] to [errorLog], keeping about the last [ERROR_LOG_MAX] bytes. */
    @Synchronized
    fun logError(text: String, now: Long = System.currentTimeMillis()) {
        runCatching {
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(java.util.Date(now))
            val old = if (errorLog.isFile) errorLog.readText() else ""
            // Logins never reach the file: people send it on with problem reports.
            val next = (old + "---- $stamp\n" + io.github.ta3hrj.elm.core.Redact.text(text.trimEnd()) + "\n").takeLast(ERROR_LOG_MAX)
            writeAtomically(errorLog, next.toByteArray())
        }
    }

    /** Subtitles downloaded for films (kept, so they do not use up the daily limit again). */
    val subtitleDir: File = File(dir, "subtitles")

    /** The OpenSubtitles login, in a file of its own: the settings file is what backups are made from. */
    val subtitleAccount = object : SubtitleAccountStore {
        private val file = File(dir, "opensubtitles.json")
        private val format = MapSerializer(String.serializer(), String.serializer())
        private var values: Map<String, String> =
            runCatching { if (file.isFile) json.decodeFromString(format, file.readText()) else emptyMap() }.getOrElse { emptyMap() }

        @Synchronized
        override fun get(key: String): String? = values[key]

        @Synchronized
        override fun put(values: Map<String, String?>) {
            val next = LinkedHashMap(this.values)
            for ((key, value) in values) if (value == null) next.remove(key) else next[key] = value
            this.values = next
            // Not kept on a full disk; the login still works until the app closes.
            runCatching { if (next.isEmpty()) file.delete() else writeAtomically(file, json.encodeToString(format, next).toByteArray()) }
        }
    }

    fun clearCaches() {
        cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    /** Written next to the target and moved over it: a crash never leaves half a file. */
    private fun writeAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        ownerOnly(tmp)
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** On Linux the files hold logins: readable by the user only. Windows profile folders are private already. */
    private fun ownerOnly(file: File) {
        runCatching {
            val perms = if (file.isDirectory) {
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)
            } else {
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
            }
            Files.setPosixFilePermissions(file.toPath(), perms)
        }
    }

    companion object {
        const val ERROR_LOG_MAX = 64 * 1024

        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun defaultDir(env: (String) -> String? = System::getenv, home: String = System.getProperty("user.home")): File {
            val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
            return if (windows) {
                File(env("APPDATA")?.ifBlank { null } ?: File(home, "AppData/Roaming").path, "ELM IPTV")
            } else {
                File(env("XDG_CONFIG_HOME")?.ifBlank { null } ?: File(home, ".config").path, "elm-iptv")
            }
        }
    }
}
