package io.github.ta3hrj.elm.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.EpgProgramme
import io.github.ta3hrj.elm.core.VodItem
import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.desktop.data.AppData
import io.github.ta3hrj.elm.desktop.data.Catalog
import io.github.ta3hrj.elm.desktop.data.DesktopSettings
import io.github.ta3hrj.elm.desktop.data.PlaylistContent
import io.github.ta3hrj.elm.desktop.data.SavedPlaylist
import io.github.ta3hrj.elm.desktop.data.Storage
import io.github.ta3hrj.elm.desktop.data.VodFlag
import io.github.ta3hrj.elm.desktop.ui.ElmTheme
import io.github.ta3hrj.elm.desktop.ui.LiveScreen
import io.github.ta3hrj.elm.desktop.ui.PlaylistsScreen
import io.github.ta3hrj.elm.desktop.ui.ProgrammeActions
import io.github.ta3hrj.elm.desktop.ui.RecordingsScreen
import io.github.ta3hrj.elm.desktop.ui.SettingsScreen
import io.github.ta3hrj.elm.desktop.ui.VodScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Draws the screens; one that breaks fails here. With -Dshots=DIR the pictures are kept. */
class ScreensTest {
    @get:Rule val tmp = TemporaryFolder()
    private val folder = System.getProperty("shots")?.let(::File)

    private fun draw(name: String, height: Int = 800, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(1100, height, Density(1f)) { ElmTheme { Surface(Modifier.fillMaxSize()) { content() } } }
        try {
            var image = scene.render()
            for (i in 1..20) image = scene.render(i * 50_000_000L)
            folder?.let { dir -> File(dir.apply { mkdirs() }, "desktop-$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        } finally {
            scene.close()
        }
    }

    @Test
    fun `every screen draws`() {
        val storage = Storage(tmp.newFolder())
        val list = SavedPlaylist(1, "Ev listem", SavedPlaylist.TYPE_XTREAM, server = "http://127.0.0.1:1", username = "u", password = "p")
        storage.save(AppData(playlists = listOf(list), settings = DesktopSettings(activePlaylistId = 1, language = "tr")))
        val s = AppState(storage, Catalog(OkHttpClient(), storage), CoroutineScope(Dispatchers.Unconfined))
        val live = listOf(
            Channel("TRT 1", "Ulusal", "http://127.0.0.1:1/live/u/p/1.ts", number = 1, catchupDays = 3, catchupType = "xc"),
            Channel("NTV", "Haber", "http://127.0.0.1:1/live/u/p/2.ts", number = 2),
        )
        val films = listOf("Aksiyon" to "Yol", "Aksiyon" to "Deniz", "Korku" to "Gece").mapIndexed { i, (c, n) -> VodItem(VodKind.MOVIE, "$i", n, c, null, "7.$i", "201$i", "mkv", i.toLong()) }
        storage.writeVod(list, films)
        s.content = PlaylistContent(live, null, emptyList())
        s.setPin("1234")
        s.setVodFlag(VodFlag("movie", "Korku", locked = true))
        s.setVodFlag(VodFlag("series", "Eski", hidden = true))
        s.loadVod(VodKind.MOVIE)
        s.playMovie(films[1])
        s.saveResume(s.playing!!, 600_000, 6_000_000)
        s.playing = null
        val now = System.currentTimeMillis()
        val coming = EpgProgramme("trt1", now + 3_600_000, now + 7_200_000, "Dizi (12)", null)
        s.toggleSeriesRecording(live[0], coming)
        draw("live") { LiveScreen(s) }
        draw("films") { VodScreen(s, VodKind.MOVIE) }
        draw("recordings") { RecordingsScreen(s) }
        draw("playlists") { PlaylistsScreen(s, welcome = false) }
        draw("programme", height = 60) { androidx.compose.foundation.layout.Row { ProgrammeActions(s, live[0], coming, now) } }
        draw("settings", height = 3_000) { SettingsScreen(s) }
    }

    /** The films as if they had been downloaded. */
    private fun Storage.writeVod(p: SavedPlaylist, items: List<VodItem>) = writeCache(
        "p${p.id}-movie.json.gz",
        kotlinx.serialization.builtins.ListSerializer(io.github.ta3hrj.elm.desktop.data.CachedVod.serializer()),
        items.map { io.github.ta3hrj.elm.desktop.data.CachedVod.from(it) },
    )
}
