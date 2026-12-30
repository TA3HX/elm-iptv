package io.github.ta3hrj.elm.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.ByteString.Companion.encodeUtf8

/** A downloaded subtitle as the player keeps it for one film or episode. */
data class SavedSubtitle(
    val language: String,
    val label: String,
    val text: String,
    /** Positive shows the lines later. */
    val offsetMs: Long = 0,
    val enabled: Boolean = true,
)

/** Where an app keeps the OpenSubtitles login. A null value removes the entry. */
interface SubtitleAccountStore {
    operator fun get(key: String): String?
    fun put(values: Map<String, String?>)
}

/** Where the downloaded subtitles are kept; only the newest ones need to stay. */
interface SubtitleFiles {
    suspend fun read(name: String): String?
    suspend fun write(name: String, text: String)
}

/**
 * Subtitles from OpenSubtitles.com for films without their own. Nothing is sent until the user searches.
 * Downloads are kept per film, so watching on does not use up the daily limit again.
 * [service] is null in builds without a key.
 */
class OnlineSubtitles(private val service: OpenSubtitles?, private val files: SubtitleFiles, private val account: SubtitleAccountStore) {
    val available: Boolean get() = service != null

    private val _user = MutableStateFlow(account[KEY_USER])
    /** Name of the signed-in OpenSubtitles account; null without one. */
    val user: StateFlow<String?> = _user.asStateFlow()

    suspend fun search(query: SubtitleQuery, language: String, videoFps: Float): List<OnlineSubtitle> =
        client().search(query, language, videoFps)

    suspend fun download(fileId: Long): OpenSubtitles.Download {
        val name = account[KEY_USER] ?: return client().download(fileId)
        val password = account[KEY_PASSWORD].orEmpty()
        val saved = savedSession() ?: signIn(name, password)
        return try {
            client().download(fileId, saved)
        } catch (e: SubtitleException) {
            if (e.reason != SubtitleException.Reason.LOGIN) throw e
            // A login lasts a day.
            client().download(fileId, signIn(name, password))
        }
    }

    /** Checks the login with the service and keeps it on this device (not in backups). */
    suspend fun signIn(name: String, password: String): OpenSubtitles.Session {
        val session = client().login(name, password)
        account.put(mapOf(KEY_USER to name, KEY_PASSWORD to password, KEY_TOKEN to session.token, KEY_HOST to session.host))
        _user.value = name
        return session
    }

    fun signOut() {
        account.put(mapOf(KEY_USER to null, KEY_PASSWORD to null, KEY_TOKEN to null, KEY_HOST to null))
        _user.value = null
    }

    private fun savedSession(): OpenSubtitles.Session? =
        account[KEY_TOKEN]?.let { OpenSubtitles.Session(it, account[KEY_HOST], null) }

    private fun client() = service ?: throw SubtitleException(SubtitleException.Reason.OTHER, "OpenSubtitles key missing")

    // ---- Kept downloads ---------------------------------------------------------------------

    suspend fun saved(mediaKey: String): SavedSubtitle? = runCatching {
        val (head, label, text) = files.read(fileFor(mediaKey))!!.split("\n", limit = 3)
        val (offset, enabled, language) = head.split("|", limit = 3)
        SavedSubtitle(language, label, text, offset.toLong(), enabled == "1")
    }.getOrNull()

    /** A full storage must not stop the film: the subtitle on screen stays, it is just not kept. */
    suspend fun save(mediaKey: String, subtitle: SavedSubtitle) {
        val head = "${subtitle.offsetMs}|${if (subtitle.enabled) 1 else 0}|${subtitle.language}"
        runCatching { files.write(fileFor(mediaKey), "$head\n${subtitle.label.replace('\n', ' ')}\n${subtitle.text}") }
    }

    /** Media keys can contain stream addresses (with logins), so the file name is only a hash. */
    private fun fileFor(mediaKey: String): String = mediaKey.encodeUtf8().sha256().hex() + ".srt"

    private companion object {
        const val KEY_USER = "opensubtitles_user"
        const val KEY_PASSWORD = "opensubtitles_password"
        const val KEY_TOKEN = "opensubtitles_token"
        const val KEY_HOST = "opensubtitles_host"
    }
}
