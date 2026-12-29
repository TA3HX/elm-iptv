package io.github.ta3hrj.elm.data

import android.content.SharedPreferences
import io.github.ta3hrj.elm.core.OnlineSubtitle
import io.github.ta3hrj.elm.core.OpenSubtitles
import io.github.ta3hrj.elm.core.SubtitleException
import io.github.ta3hrj.elm.core.SubtitleQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** A downloaded subtitle as the player keeps it for one film or episode. */
data class SavedSubtitle(
    val language: String,
    val label: String,
    val text: String,
    /** Positive shows the lines later. */
    val offsetMs: Long = 0,
    val enabled: Boolean = true,
)

/**
 * Subtitles from OpenSubtitles.com for films without their own. Nothing is sent until the user searches.
 * Downloads are kept per film, so watching on does not use up the daily limit again.
 * [service] is null in builds without a key.
 */
class OnlineSubtitles(private val service: OpenSubtitles?, private val dir: File, private val prefs: SharedPreferences) {
    val available: Boolean get() = service != null

    private val _user = MutableStateFlow(prefs.getString(KEY_USER, null))
    /** Name of the signed-in OpenSubtitles account; null without one. */
    val user: StateFlow<String?> = _user.asStateFlow()

    suspend fun search(query: SubtitleQuery, language: String, videoFps: Float): List<OnlineSubtitle> =
        client().search(query, language, videoFps)

    suspend fun download(fileId: Long): OpenSubtitles.Download {
        val name = prefs.getString(KEY_USER, null) ?: return client().download(fileId)
        val password = prefs.getString(KEY_PASSWORD, null).orEmpty()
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
        prefs.edit()
            .putString(KEY_USER, name).putString(KEY_PASSWORD, password)
            .putString(KEY_TOKEN, session.token).putString(KEY_HOST, session.host)
            .apply()
        _user.value = name
        return session
    }

    fun signOut() {
        prefs.edit().remove(KEY_USER).remove(KEY_PASSWORD).remove(KEY_TOKEN).remove(KEY_HOST).apply()
        _user.value = null
    }

    private fun savedSession(): OpenSubtitles.Session? =
        prefs.getString(KEY_TOKEN, null)?.let { OpenSubtitles.Session(it, prefs.getString(KEY_HOST, null), null) }

    private fun client() = service ?: throw SubtitleException(SubtitleException.Reason.OTHER, "OpenSubtitles key missing")

    // ---- Kept downloads ---------------------------------------------------------------------

    suspend fun saved(mediaKey: String): SavedSubtitle? = withContext(Dispatchers.IO) {
        runCatching {
            val file = fileFor(mediaKey)
            if (!file.isFile) return@runCatching null
            val (head, label, text) = file.readText().split("\n", limit = 3)
            val (offset, enabled, language) = head.split("|", limit = 3)
            SavedSubtitle(language, label, text, offset.toLong(), enabled == "1")
        }.getOrNull()
    }

    suspend fun save(mediaKey: String, subtitle: SavedSubtitle) = withContext(Dispatchers.IO) {
        // A full storage must not stop the film: the subtitle on screen stays, it is just not kept.
        runCatching {
            dir.mkdirs()
            val file = fileFor(mediaKey)
            val part = File(dir, file.name + ".part")
            part.writeText("${subtitle.offsetMs}|${if (subtitle.enabled) 1 else 0}|${subtitle.language}\n${subtitle.label.replace('\n', ' ')}\n${subtitle.text}")
            if (!part.renameTo(file)) part.delete()
            dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEEP).forEach { it.delete() }
        }
        Unit
    }

    /** Media keys can contain stream addresses (with logins), so the file name is only a hash. */
    private fun fileFor(mediaKey: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(mediaKey.toByteArray())
        return File(dir, hash.joinToString("") { "%02x".format(java.util.Locale.ROOT, it) } + ".srt")
    }

    private companion object {
        const val KEEP = 100
        const val KEY_USER = "opensubtitles_user"
        const val KEY_PASSWORD = "opensubtitles_password"
        const val KEY_TOKEN = "opensubtitles_token"
        const val KEY_HOST = "opensubtitles_host"
    }
}
