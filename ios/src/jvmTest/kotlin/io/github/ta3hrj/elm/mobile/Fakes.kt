package io.github.ta3hrj.elm.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.github.ta3hrj.elm.core.HttpAnswer
import io.github.ta3hrj.elm.core.HttpFetcher
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.Json

class FakeFiles : Files {
    val files = LinkedHashMap<String, String>()
    override fun read(name: String) = files[name]
    override fun write(name: String, text: String) { files[name] = text }
    override fun delete(name: String) { files.remove(name) }
}

/** Answers by a part of the address; everything else cannot be reached. */
class FakeHttp(vararg answers: Pair<String, String>) : HttpFetcher {
    val answers = answers.toMap(LinkedHashMap())
    val requests = ArrayList<String>()

    override suspend fun <T> get(url: String, userAgent: String, read: (HttpAnswer) -> T): T {
        requests += url
        val body = answers.entries.firstOrNull { it.key in url }?.value ?: throw okio.IOException("offline $url")
        return read(object : HttpAnswer {
            override val code = 200
            override fun text() = body
            override fun lines() = body.lineSequence()
            override fun jsonArray(): Sequence<JsonElement>? = (Json.parseToJsonElement(body) as? JsonArray)?.asSequence()
        })
    }
}

class FakeEngine : VideoEngine {
    override var onEvent: (VideoEngine.Event) -> Unit = {}
    val opened = ArrayList<String>()
    var closed = 0
    var isPausedNow = false
    var isFilled = false
    override fun open(url: String, userAgent: String) { opened += url; isPausedNow = false }
    override fun close() { closed++ }
    override fun setPaused(paused: Boolean) { isPausedNow = paused }
    override fun audioTracks() = listOf(Track(1, "Türkçe", true), Track(2, "English", false))
    override fun subtitleTracks() = emptyList<Track>()
    override fun selectAudio(id: Int) = Unit
    override fun selectSubtitle(id: Int) = Unit
    override fun setFill(fill: Boolean) { isFilled = fill }

    @Composable
    override fun Surface(modifier: Modifier) = Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF3A6B35), Color(0xFF8AA35A)))))
}

fun m3u(vararg channels: Triple<String, String, String>) =
    "#EXTM3U\n" + channels.joinToString("\n") { (name, group, url) -> "#EXTINF:-1 group-title=\"$group\",$name\n$url" }
