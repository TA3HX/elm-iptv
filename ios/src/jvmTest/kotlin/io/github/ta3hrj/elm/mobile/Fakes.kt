package io.github.ta3hrj.elm.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.github.ta3hrj.elm.core.HttpAnswer
import io.github.ta3hrj.elm.core.HttpFetcher
import io.github.ta3hrj.elm.core.HttpRequest
import io.github.ta3hrj.elm.core.Measured
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.Json
import okio.Buffer
import okio.BufferedSource
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

class FakeFiles : Files {
    val files = LinkedHashMap<String, String>()
    override fun read(name: String) = files[name]
    override fun write(name: String, text: String, replaceable: Boolean) { files[name] = text }
    override fun delete(name: String) { files.remove(name) }
}

/** Answers by a part of the address; everything else cannot be reached. */
class FakeHttp(vararg answers: Pair<String, String>) : HttpFetcher {
    val answers = answers.toMap(LinkedHashMap())
    val requests = ArrayList<String>()
    val sent = ArrayList<HttpRequest>()

    private fun answer(url: String): String {
        requests += url
        return answers.entries.firstOrNull { it.key in url }?.value ?: throw okio.IOException("offline $url")
    }

    override suspend fun <T> get(url: String, userAgent: String, read: (HttpAnswer) -> T): T {
        val body = answer(url)
        return read(object : HttpAnswer {
            override val code = 200
            override fun text() = body
            override fun lines() = body.lineSequence()
            override fun jsonArray(): Sequence<JsonElement>? = (Json.parseToJsonElement(body) as? JsonArray)?.asSequence()
        })
    }

    override suspend fun <T> download(url: String, userAgent: String, read: (code: Int, source: BufferedSource) -> T): T =
        read(200, Buffer().writeUtf8(answer(url)))

    override suspend fun measure(url: String, userAgent: String, maxMs: Long, maxBytes: Long): Measured = Measured(200, 40, answer(url).length.toLong(), 1_000)

    override suspend fun send(request: HttpRequest, maxBytes: Long): Pair<Int, String> {
        sent += request
        return 200 to answer(request.url)
    }
}

class FakeEngine : VideoEngine {
    override var onEvent: (VideoEngine.Event) -> Unit = {}
    val opened = ArrayList<String>()
    val starts = ArrayList<Long>()
    val recorded = ArrayList<String>()
    var isRecording = false
    var closed = 0
    var isPausedNow = false
    var isFilled = false
    var at = 0L
    var length = 0L
    var subtitles = emptyList<Track>()
    var subtitle: Int? = null
    override fun open(url: String, userAgent: String, startMs: Long) { opened += url; starts += startMs; at = startMs; isPausedNow = false }
    override fun close() { closed++; stopRecording() }
    override fun setPaused(paused: Boolean) { isPausedNow = paused }
    override fun position() = at
    override fun duration() = length
    override fun seek(ms: Long) { at = ms }
    override fun audioTracks() = listOf(Track(1, "Türkçe", true), Track(2, "English", false))
    override fun subtitleTracks() = subtitles
    override fun selectAudio(id: Int) = Unit
    override fun selectSubtitle(id: Int) { subtitle = id }
    override fun setFill(fill: Boolean) { isFilled = fill }
    var speed = 1f
    var delay = 0
    var silent = false
    var ahead = 0
    override fun setRate(rate: Float) { speed = rate }
    override fun setAudioDelay(ms: Int) { delay = ms }
    override fun setMuted(muted: Boolean) { silent = muted }
    override fun setBuffer(ms: Int) { ahead = ms }
    override fun startRecording(name: String): Boolean { recorded += name; isRecording = true; return true }
    override fun stopRecording() { if (isRecording) { isRecording = false; ended++ } }
    var written = 0L
    /** Recordings that ended and whose file was not reported yet. */
    var ended = 0
    override fun recordedBytes() = written
    override var onRecorded: (Boolean) -> Unit = {}

    @Composable
    override fun Surface(modifier: Modifier) = Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF3A6B35), Color(0xFF8AA35A)))))
}

class FakeDevice : Device {
    var shared: Pair<String, String>? = null
    var files = listOf<RecordingFile>()
    override fun pickText(done: (String?) -> Unit) = done(null)
    override fun shareText(name: String, text: String) { shared = name to text }
    override fun recordings() = files
    override fun deleteRecording(name: String) { files = files.filter { it.name != name } }
    override fun shareRecording(name: String) = Unit
    val reminders = LinkedHashMap<Long, Long>()
    var allowsReminders = true
    val opened = ArrayList<String>()
    var hasApps = true
    override fun remind(id: Long, title: String, text: String, at: Long, done: (Boolean) -> Unit) { if (allowsReminders) reminders[id] = at; done(allowsReminders) }
    override fun forgetReminder(id: Long) { reminders.remove(id) }
    override fun openApp(url: String, done: (Boolean) -> Unit) { opened += url; done(hasApps) }
}

/** The cipher of the desktop app's backups, so the tests check the format they share. */
object JvmCipher : BackupCipher {
    private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray, iterations: Int) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(PBEKeySpec(password.toCharArray(), salt, iterations, 256)).encoded
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
    }

    override fun encrypt(text: String, password: String, iterations: Int): BackupCipher.Sealed {
        val salt = Random.nextBytes(16)
        val iv = Random.nextBytes(12)
        val data = cipher(Cipher.ENCRYPT_MODE, password, salt, iv, iterations).doFinal(text.encodeToByteArray())
        return Base64.getEncoder().run { BackupCipher.Sealed(encodeToString(salt), encodeToString(iv), encodeToString(data)) }
    }

    override fun decrypt(sealed: BackupCipher.Sealed, password: String, iterations: Int): String? = runCatching {
        Base64.getDecoder().run { cipher(Cipher.DECRYPT_MODE, password, decode(sealed.salt), decode(sealed.iv), iterations).doFinal(decode(sealed.data)).decodeToString() }
    }.getOrNull()
}

fun m3u(vararg channels: Triple<String, String, String>) =
    "#EXTM3U\n" + channels.joinToString("\n") { (name, group, url) -> "#EXTINF:-1 group-title=\"$group\",$name\n$url" }
