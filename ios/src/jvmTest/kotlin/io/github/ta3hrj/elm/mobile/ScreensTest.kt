package io.github.ta3hrj.elm.mobile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Density
import io.github.ta3hrj.elm.mobile.ui.App
import io.github.ta3hrj.elm.mobile.ui.Tab
import io.github.ta3hrj.elm.mobile.ui.drawEmblem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** Draws every screen; a screen that breaks fails here, without a Mac. With -Dshots=DIR the pictures are kept. */
class ScreensTest {
    private val folder = System.getProperty("shots")?.let(::File)

    private fun draw(name: String, width: Int = 393, height: Int = 852, density: Float = 2f, content: @Composable () -> Unit) {
        val scene = ImageComposeScene((width * density).toInt(), (height * density).toInt(), Density(density), content = content)
        try {
            var image = scene.render()
            // A few frames, for lists and animations to settle.
            for (i in 1..30) image = scene.render(i * 50_000_000L)
            folder?.let { dir -> File(dir.apply { mkdirs() }, "$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        } finally {
            scene.close()
        }
    }

    private fun withModel(playlist: Boolean = true, language: String = "tr", block: (AppModel) -> Unit) {
        val names = listOf("TRT 1 HD" to "Ulusal", "ATV HD" to "Ulusal", "Kanal D HD" to "Ulusal", "Show TV" to "Ulusal", "TRT Haber" to "Haber", "NTV" to "Haber",
            "beIN Sports Haber" to "Spor", "TRT Spor Yıldız – çok uzun adı olan bir kanal, iki satıra sığmayacak kadar uzun" to "Spor", "TRT Çocuk" to "Çocuk", "Film" to "Film")
        val list = m3u(*names.mapIndexed { i, (n, g) -> Triple(n, g, if (g == "Film") "http://h.example/movie/u/p/1.mkv" else "http://h.example/live/u/p/$i.ts") }.toTypedArray())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val model = AppModel(FakeFiles(), FakeHttp("list" to list), FakeEngine(), scope, Dispatchers.Unconfined, now = { 0L })
        model.setLanguage(language)
        if (playlist) runBlocking { model.addPlaylist(SavedPlaylist(0, "Ev listem", SavedPlaylist.TYPE_M3U, url = "http://h.example/list")) }
        block(model)
        scope.cancel()
    }

    @Test
    fun lists() = withModel { model ->
        model.index.all.take(2).forEach(model::toggleFavorite)
        for (tab in Tab.entries) draw("tab-${tab.name.lowercase()}") { App(model, startTab = tab) }
    }

    @Test
    fun welcome() {
        withModel(playlist = false) { model -> draw("welcome-tr") { App(model) } }
        withModel(playlist = false, language = "en") { model -> draw("welcome-en-small", 320, 568) { App(model) } }
    }

    @Test
    fun player() = withModel { model ->
        model.watch(model.index.all[1], model.index.all)
        draw("player-opening") { App(model) }
        (model.engine as FakeEngine).onEvent(VideoEngine.Event.PLAYING)
        draw("player-portrait") { App(model) }
        draw("player-landscape", 852, 393) { App(model) }
    }

    /** The app icon, 1024 px and without transparency as Apple wants it. */
    @Test
    fun icon() = draw("icon", 1024, 1024, 1f) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0xFF0E1116))
            scale(0.82f) { drawEmblem() }
        }
    }
}
