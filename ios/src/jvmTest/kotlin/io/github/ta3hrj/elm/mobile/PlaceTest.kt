package io.github.ta3hrj.elm.mobile

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import io.github.ta3hrj.elm.mobile.ui.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalComposeUiApi::class)
class PlaceTest {
    @Test
    fun closingAChannelGoesBackToTheOpenCategory() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val list = m3u(Triple("A", "G", "http://h.example/live/u/p/1.ts"), Triple("B", "G", "http://h.example/live/u/p/2.ts"))
        val model = AppModel(FakeFiles(), FakeHttp("list" to list), FakeEngine(), FakeDevice(), JvmCipher, scope, Dispatchers.Unconfined, now = { 0L })
        runBlocking { model.addPlaylist(SavedPlaylist(0, "L", SavedPlaylist.TYPE_M3U, url = "http://h.example/list")) }
        val scene = ImageComposeScene(400, 800) { App(model) }
        var time = 0L
        fun picture(): ByteArray {
            var image = scene.render(time)
            repeat(40) {
                time += 50_000_000L
                image = scene.render(time)
            }
            return image.encodeToData()!!.bytes
        }
        try {
            val start = picture()
            // The first row, "All channels".
            scene.sendPointerEvent(PointerEventType.Press, Offset(100f, 80f))
            scene.sendPointerEvent(PointerEventType.Release, Offset(100f, 80f))
            val category = picture()
            assertFalse(start.contentEquals(category), "the category did not open")
            model.watch(model.index.all.first(), model.index.all)
            picture()
            model.stopWatching()
            assertContentEquals(category, picture())
        } finally {
            scene.close()
            scope.cancel()
        }
    }
}
