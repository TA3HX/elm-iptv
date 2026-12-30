package io.github.ta3hrj.elm.mobile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Density
import io.github.ta3hrj.elm.core.EpgProgramme
import io.github.ta3hrj.elm.core.SavedSubtitle
import io.github.ta3hrj.elm.core.VodItem
import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.mobile.ui.App
import io.github.ta3hrj.elm.mobile.ui.CamerasScreen
import io.github.ta3hrj.elm.mobile.ui.ChannelMenu
import io.github.ta3hrj.elm.mobile.ui.ConnectionPage
import io.github.ta3hrj.elm.mobile.ui.ElmTheme
import io.github.ta3hrj.elm.mobile.ui.GuideGrid
import io.github.ta3hrj.elm.mobile.ui.GuideList
import io.github.ta3hrj.elm.mobile.ui.HiddenPage
import io.github.ta3hrj.elm.mobile.ui.ListPlace
import io.github.ta3hrj.elm.mobile.ui.PlaybackPage
import io.github.ta3hrj.elm.mobile.ui.ProblemsPage
import io.github.ta3hrj.elm.mobile.ui.ProfileChooser
import io.github.ta3hrj.elm.mobile.ui.ProfilesPage
import io.github.ta3hrj.elm.mobile.ui.ProgrammeDialog
import io.github.ta3hrj.elm.mobile.ui.RemindersPage
import io.github.ta3hrj.elm.mobile.ui.Tab
import io.github.ta3hrj.elm.mobile.ui.TextPrimary
import io.github.ta3hrj.elm.mobile.ui.VodDetail
import io.github.ta3hrj.elm.mobile.ui.brandGlow
import io.github.ta3hrj.elm.mobile.ui.drawEmblem
import java.io.File
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat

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

    /** A screen on its own, as it looks inside the app. */
    private fun drawAlone(name: String, content: @Composable () -> Unit) = draw(name) {
        ElmTheme { CompositionLocalProvider(LocalContentColor provides TextPrimary) { Box(Modifier.fillMaxSize().brandGlow()) { content() } } }
    }

    private fun withModel(playlist: Boolean = true, language: String = "tr", now: Long = 0, guide: String? = null, subtitleKey: String = "", block: (AppModel) -> Unit) {
        val names = listOf("TRT 1 HD" to "Ulusal", "ATV HD" to "Ulusal", "Kanal D HD" to "Ulusal", "Show TV" to "Ulusal", "TRT Haber" to "Haber", "NTV" to "Haber",
            "beIN Sports Haber" to "Spor", "TRT Spor Yıldız – çok uzun adı olan bir kanal, iki satıra sığmayacak kadar uzun" to "Spor", "TRT Çocuk" to "Çocuk", "Film" to "Film")
        val list = m3u(*names.mapIndexed { i, (n, g) -> Triple(n, g, if (g == "Film") "http://h.example/movie/u/p/1.mkv" else "http://h.example/live/u/p/$i.ts") }.toTypedArray())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val text = if (guide == null) list else list.replace("#EXTM3U", "#EXTM3U url-tvg=\"http://h.example/guide.xml\" catchup=\"shift\" catchup-days=\"3\"")
        val model = AppModel(FakeFiles(), FakeHttp("list" to text, "guide.xml" to guide.orEmpty()), FakeEngine(), FakeDevice(), JvmCipher, scope, Dispatchers.Unconfined, subtitleKey, now = { now })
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

    @Test
    fun films() = withModel(subtitleKey = "TESTKEY") { model ->
        val film = VodItem(VodKind.MOVIE, "http://h.example/movie/u/p/1.mkv", "Film", "Film", null, "7.4", "2021", "mkv", null)
        drawAlone("film") { VodDetail(model, film) {} }
        model.watchFilm(Watching.Film(film))
        (model.engine as FakeEngine).run {
            length = 6_000_000
            at = 1_200_000
            subtitles = listOf(Track(-1, "Disable", true), Track(3, "Track 1 - [Turkish]", false))
            onEvent(VideoEngine.Event.PLAYING)
        }
        runBlocking { model.subtitles!!.use(SavedSubtitle("tr", "Film.2021.1080p", "1\n00:00:01,000 --> 01:00:00,000\nMerhaba\ndünya\n")) }
        draw("film-portrait") { App(model) }
        draw("film-landscape", 852, 393) { App(model) }
        model.stopWatching()
    }

    @Test
    fun guideAndArchive() {
        val now = 1_794_162_600_000L
        val guide = """<tv><channel id="1"><display-name>TRT 1 HD</display-name></channel>
            <programme channel="1" start="20261108200000 +0300" stop="20261108210000 +0300"><title>Ana Haber</title><desc>Günün haberleri</desc></programme>
            <programme channel="1" start="20261108210000 +0300" stop="20261108230000 +0300"><title>Dizi</title></programme>
            <programme channel="1" start="20261109000000 +0300" stop="20261109010000 +0300"><title>Belgesel</title></programme></tv>"""
        withModel(now = now, guide = guide) { model ->
            val channel = model.index.all.first()
            draw("guide-list") { App(model, startTab = Tab.CHANNELS) }
            drawAlone("guide") { GuideList(model, channel) }
            model.watchArchive(channel, model.guide.programmes(channel.streamUrl).first())
            draw("archive") { App(model) }
        }
    }

    @Test
    fun profilesAndSettings() {
        val now = 1_794_162_600_000L
        val guide = """<tv><channel id="1"><display-name>TRT 1 HD</display-name></channel><channel id="2"><display-name>ATV HD</display-name></channel>
            <programme channel="1" start="20261108200000 +0300" stop="20261108210000 +0300"><title>Ana Haber</title><desc>Günün haberleri</desc></programme>
            <programme channel="1" start="20261108210000 +0300" stop="20261108230000 +0300"><title>Dizi</title></programme>
            <programme channel="2" start="20261108203000 +0300" stop="20261108220000 +0300"><title>Yarışma</title></programme></tv>"""
        withModel(now = now, guide = guide) { model ->
            model.setPin("1234")
            model.saveProfile(Profile(0, "Ela", Profile.COLORS[1], kids = true, allowedLive = listOf("Çocuk")))
            model.setGroup(Scopes.LIVE, "Spor", locked = true)
            model.addToList("Akşam", model.index.all.first())
            val channel = model.index.all.first()
            val later = EpgProgramme("1", now + 3_600_000, now + 7_200_000, "Film kuşağı", "Uzun bir açıklama")
            model.toggleReminder(channel, later)
            model.setGroup(Scopes.LIVE, "Haber", hidden = true)
            model.problems.add("Playing failed")
            drawAlone("grid") { GuideGrid(model, "Tüm kanallar", model.index.all) {} }
            drawAlone("profiles") { ProfilesPage(model) {} }
            drawAlone("reminders") { RemindersPage(model) {} }
            drawAlone("hidden") { HiddenPage(model) {} }
            drawAlone("playback") { PlaybackPage(model) {} }
            drawAlone("connection") { ConnectionPage(model) {} }
            drawAlone("problems") { ProblemsPage(model) {} }
            drawAlone("programme") { ProgrammeDialog(model, channel, later) {} }
            drawAlone("channel-menu") { ChannelMenu(model, channel, ListPlace(null)) {} }
            model.lockNow()
            draw("locked-list") { App(model) }
            model.askPin {}
            draw("pin") { App(model) }
            model.pinRequest = null
            drawAlone("chooser") { ProfileChooser(model) }
            for (c in model.index.all.take(3)) model.addToMulti(c)
            draw("multi-portrait") { App(model) }
            draw("multi-landscape", 852, 393) { App(model) }
            model.closeMulti()
        }
    }

    @Test
    fun cameras() = withModel(playlist = false) { model ->
        model.addCamera("Kapı", "rtsp://admin:secret@192.168.1.20:554/s1")
        drawAlone("cameras") { CamerasScreen(model) {} }
        draw("cameras-list") { App(model) }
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
