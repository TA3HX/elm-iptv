package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.SavedSubtitle
import io.github.ta3hrj.elm.core.VodKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Guide, archive, films, subtitles, cameras, recording and backups. */
@OptIn(ExperimentalCoroutinesApi::class)
class FeaturesTest {
    private val files = FakeFiles()
    private val engine = FakeEngine()
    private val device = FakeDevice()

    /** 2026-11-08 21:30 in Istanbul. */
    private var time = 1_794_162_600_000L
    private val http = FakeHttp(
        "list.m3u" to """
            #EXTM3U url-tvg="http://h.example/guide.xml"
            #EXTINF:-1 tvg-id="one" catchup="append" catchup-days="3" catchup-source="?utc={utc}" group-title="News",One
            http://h.example/one.m3u8
            #EXTINF:-1 group-title="Films",A Film (2021)
            http://h.example/movie/u/p/7.mp4
            #EXTINF:-1 group-title="Series",Show S01 E02
            http://h.example/series/u/p/9.mkv
            #EXTINF:-1 group-title="Series",Show S01 E01
            http://h.example/series/u/p/8.mkv
        """.trimIndent(),
        "guide.xml" to """<tv><channel id="one"><display-name>One</display-name></channel>
            <programme channel="one" start="20261108200000 +0300" stop="20261108210000 +0300"><title>Before</title></programme>
            <programme channel="one" start="20261108210000 +0300" stop="20261108220000 +0300"><title>Now</title></programme></tv>""",
    )

    private fun TestScope.model(key: String = ""): AppModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return AppModel(files, http, engine, device, JvmCipher, CoroutineScope(SupervisorJob() + dispatcher), dispatcher, key, now = { time })
    }

    private suspend fun TestScope.withList(key: String = ""): AppModel = model(key).also {
        assertNull(it.addPlaylist(SavedPlaylist(0, "L", SavedPlaylist.TYPE_M3U, url = "http://h.example/list.m3u")))
        settle()
    }

    /** A playing film keeps timers running, so "until idle" would never come. */
    private fun TestScope.settle() {
        advanceTimeBy(100)
        runCurrent()
    }

    @Test
    fun showsTheGuideAndPlaysAPastProgramme() = runTest {
        val model = withList()
        val one = model.index.all.single()
        assertEquals("Now", model.guide.now(one.streamUrl, time)?.title)
        val (before, now) = model.guide.programmes(one.streamUrl)
        assertTrue(model.canReplay(one, before))
        assertFalse(model.canReplay(one, now))
        model.watchArchive(one, before)
        assertEquals("http://h.example/one.m3u8?utc=${before.start / 1000}", engine.opened.last())
        assertEquals(3_600_000L, model.playback.duration)
        model.stopWatching()

        // The kept guide is used the next time, and again when a new one cannot be had.
        http.answers.clear()
        time += Library.GUIDE_MAX_AGE_MS / 2
        val asked = http.requests.size
        val again = model()
        settle()
        assertEquals(2, again.guide.programmes(one.streamUrl).size)
        assertEquals(asked, http.requests.size)
        time += Library.GUIDE_MAX_AGE_MS
        val late = model()
        settle()
        assertEquals(2, late.guide.programmes(one.streamUrl).size)
    }

    @Test
    fun theGuideCanBeMovedAndTakenFromElsewhere() = runTest {
        val model = withList()
        val one = model.index.all.single()
        val start = model.guide.programmes(one.streamUrl).first().start
        model.setGuide(model.playlist!!.id, " http://h.example/guide.xml?own=1 ", 60)
        settle()
        assertTrue(http.requests.last().endsWith("own=1"))
        assertEquals(start + 3_600_000, model.guide.programmes(one.streamUrl).first().start)
    }

    @Test
    fun aFilmGoesOnWhereItWasLeft() = runTest {
        val model = withList()
        model.loadVod(VodKind.MOVIE)
        settle()
        val film = model.vod.getValue(VodKind.MOVIE).all.single()
        model.watchFilm(Watching.Film(film))
        engine.length = 6_000_000
        engine.onEvent(VideoEngine.Event.PLAYING)
        engine.at = 1_200_000
        advanceTimeBy(11_000)
        model.stopWatching()
        settle()

        val again = model()
        settle()
        assertEquals(1_200_000, again.begun(VodKind.MOVIE).single().position)
        again.watchFilm(Watching.Film(film))
        assertEquals(1_200_000, engine.starts.last())
        engine.onEvent(VideoEngine.Event.PLAYING)
        // Nearly at the end counts as seen.
        engine.at = 5_990_000
        advanceTimeBy(1_000)
        engine.onEvent(VideoEngine.Event.ENDED)
        assertEquals(Playback.State.ENDED, again.playback.state)
        assertTrue(again.begun(VodKind.MOVIE).isEmpty())
        again.stopWatching()
    }

    @Test
    fun aBrokenFilmIsOpenedAgainAtItsPlaceAndAPauseKeepsTheStream() = runTest {
        val playback = Playback(engine, backgroundScope)
        engine.length = 6_000_000
        playback.open("u", "a", film = true)
        engine.onEvent(VideoEngine.Event.PLAYING)
        engine.at = 60_000
        advanceTimeBy(1_000)
        engine.onEvent(VideoEngine.Event.ENDED)
        advanceTimeBy(1_000)
        assertEquals(listOf(0L, 60_000L), engine.starts)
        engine.onEvent(VideoEngine.Event.PLAYING)
        playback.togglePause()
        playback.seek(90_000)
        playback.togglePause()
        assertEquals(2, engine.opened.size)
        assertEquals(90_000, engine.at)
        playback.togglePause()
        // Paused by hand: coming back to the app does not start it.
        playback.background()
        playback.foreground()
        assertEquals(2, engine.opened.size)
        playback.togglePause()
        assertEquals(90_000, engine.starts.last())
        playback.close()
    }

    @Test
    fun seriesPlayOneEpisodeAfterTheOther() = runTest {
        val model = withList()
        model.loadVod(VodKind.SERIES)
        settle()
        val show = model.vod.getValue(VodKind.SERIES).all.single()
        val episodes = model.seriesInfo(show)!!.seasons.getValue(1)
        assertEquals(listOf(1, 2), episodes.map { it.number })
        model.watchFilm(Watching.Film(show, episodes[0], episodes.drop(1)))
        engine.length = 1_000_000
        engine.onEvent(VideoEngine.Event.PLAYING)
        engine.at = 999_000
        advanceTimeBy(1_000)
        engine.onEvent(VideoEngine.Event.ENDED)
        // First a few seconds to say no.
        runCurrent()
        assertEquals(2, model.upNext?.episode?.number)
        assertEquals(1, engine.opened.size)
        advanceTimeBy(AppModel.NEXT_AFTER_S * 1_000L + 1)
        assertEquals("http://h.example/series/u/p/9.mkv", engine.opened.last())
        assertNull(model.upNext)
        assertNull(model.nextEpisode())
        model.stopWatching()
    }

    @Test
    fun watchLaterIsKept() = runTest {
        val model = withList()
        model.loadVod(VodKind.MOVIE)
        settle()
        val film = model.vod.getValue(VodKind.MOVIE).all.single()
        model.toggleKept(film)
        assertEquals(listOf(film), model.kept(VodKind.MOVIE))
        model.toggleKept(film)
        assertTrue(model.kept(VodKind.MOVIE).isEmpty())
    }

    @Test
    fun aDownloadedSubtitleIsDrawnMovedAndRemembered() = runTest {
        val model = withList()
        model.loadVod(VodKind.MOVIE)
        settle()
        val film = Watching.Film(model.vod.getValue(VodKind.MOVIE).all.single())
        model.watchFilm(film)
        val subtitles = model.subtitles!!
        assertEquals(2021, subtitles.query.year)
        assertFalse(subtitles.use(SavedSubtitle("tr", "x", "nothing")))
        assertTrue(subtitles.use(SavedSubtitle("tr", "x", "1\n00:00:01,000 --> 00:00:02,000\nMerhaba\n")))
        assertEquals("Merhaba", subtitles.lines(1_500))
        subtitles.shift(500)
        assertEquals("", subtitles.lines(1_200))
        settle()
        model.stopWatching()

        model.watchFilm(film)
        engine.onEvent(VideoEngine.Event.PLAYING)
        advanceTimeBy(2_000)
        assertEquals("Merhaba", model.subtitles!!.lines(2_400))
        assertEquals(VideoEngine.NO_SUBTITLE, engine.subtitle)
        // The film's address, which can hold a login, is not in a file's name.
        assertTrue(files.files.keys.none { "h.example" in it })
        model.stopWatching()
    }

    @Test
    fun filmsStartWithTheChosenSubtitleLanguage() = runTest {
        val model = withList()
        model.setSubtitleLanguage("tr")
        model.loadVod(VodKind.MOVIE)
        settle()
        engine.subtitles = listOf(Track(-1, "Disable", true), Track(2, "Track 1 - [English]", false), Track(3, "Forced - [Turkish]", false), Track(4, "Track 3 - [Turkish]", false))
        model.watchFilm(Watching.Film(model.vod.getValue(VodKind.MOVIE).all.single()))
        engine.onEvent(VideoEngine.Event.PLAYING)
        advanceTimeBy(2_000)
        assertEquals(4, engine.subtitle)
        model.stopWatching()
    }

    @Test
    fun theSubtitleSearchSendsTheKeyOnlyToItsService() = runTest {
        http.answers["api.opensubtitles.com"] = """{"data":[]}"""
        val model = withList("TESTKEY")
        assertTrue(model.subtitleService.available)
        model.subtitleService.search(io.github.ta3hrj.elm.core.SubtitleQuery.parse("A Film (2021)"), "tr", 0f)
        assertTrue(http.sent.isNotEmpty())
        assertTrue(http.sent.all { it.url.startsWith("https://api.opensubtitles.com/") && it.headers["Api-Key"] == "TESTKEY" })
        assertFalse(withListAgain().subtitleService.available)
    }

    private fun TestScope.withListAgain() = model()

    @Test
    fun camerasAreAListOfTheirOwnAndNothingIsDownloaded() = runTest {
        val model = model()
        assertNotNull(model.addCamera("Door", "ftp://x"))
        assertNull(model.addCamera("Door", "rtsp://admin:geheim@192.168.1.20:554/s1"))
        assertNull(model.addCamera("", "http://192.168.1.21/v.m3u8"))
        settle()
        assertEquals("Door", model.index.all.first().name)
        assertEquals(2, model.index.all.size)
        assertEquals("rtsp://admin:geheim@192.168.1.20:554/s1", model.index.all.first().streamUrl)
        assertTrue(http.requests.isEmpty())
        model.watch(model.index.all.first(), model.index.all)
        assertFalse(model.canRecord)
        model.stopWatching()
        model.cameras().forEach(model::removeCamera)
        settle()
        assertNull(model.playlist)
        assertFalse(files.files.values.any { "geheim" in it })
    }

    @Test
    fun recordsTheChannelOnScreen() = runTest {
        val model = withList()
        model.watch(model.index.all.single(), model.index.all)
        model.toggleRecording()
        assertFalse(model.recording)
        engine.onEvent(VideoEngine.Event.PLAYING)
        model.toggleRecording()
        assertTrue(model.recording && engine.isRecording)
        assertTrue(engine.recorded.single().startsWith("One 2026-11-"), engine.recorded.single())
        // A break goes on in a second file.
        engine.onEvent(VideoEngine.Event.ENDED)
        advanceTimeBy(600)
        engine.onEvent(VideoEngine.Event.PLAYING)
        assertEquals(2, engine.recorded.size)
        engine.written = 5_000_000
        advanceTimeBy(1_100)
        assertEquals(5_000_000, model.recordedBytes)
        model.background()
        assertFalse(model.recording || engine.isRecording)
        // "Saved" is only said when the files are there.
        assertNull(model.message)
        assertEquals(2, engine.ended)
        engine.onRecorded(false)
        assertNull(model.message)
        engine.onRecorded(true)
        assertTrue("saved" in model.message!!)
        model.stopWatching()
    }

    @Test
    fun aRecordingThatWritesNothingOrLosesItsStreamEnds() = runTest {
        val model = withList()
        model.watch(model.index.all.single(), model.index.all)
        engine.onEvent(VideoEngine.Event.PLAYING)
        model.toggleRecording()
        advanceTimeBy(11_000)
        assertFalse(model.recording)
        engine.onRecorded(false)
        assertTrue("Nothing was recorded" in model.message!!)

        model.toggleRecording()
        engine.written = 1
        repeat(5) {
            engine.onEvent(VideoEngine.Event.FAILED)
            advanceTimeBy(10_001)
            runCurrent()
        }
        assertEquals(Playback.State.FAILED, model.playback.state)
        assertFalse(model.recording)
        model.stopWatching()
    }

    @Test
    fun aFilmOfUnknownLengthThatStopsDoesNotStartTheNextEpisode() = runTest {
        val model = withList()
        model.loadVod(VodKind.SERIES)
        settle()
        val show = model.vod.getValue(VodKind.SERIES).all.single()
        val episodes = model.seriesInfo(show)!!.seasons.getValue(1)
        model.watchFilm(Watching.Film(show, episodes[0], episodes.drop(1)))
        engine.onEvent(VideoEngine.Event.PLAYING)
        engine.at = 600_000
        advanceTimeBy(1_000)
        engine.onEvent(VideoEngine.Event.ENDED)
        assertEquals(1, engine.opened.size)
        assertEquals(Playback.State.ENDED, model.playback.state)
        model.playback.togglePause()
        assertEquals(600_000, engine.starts.last())
        model.stopWatching()
        assertEquals(600_000, model.begun(VodKind.SERIES).single().position)
    }

    @Test
    fun theEndIsNoticedAtThePlaceThatWasJustSaved() = runTest {
        val model = withList()
        model.loadVod(VodKind.MOVIE)
        settle()
        model.watchFilm(Watching.Film(model.vod.getValue(VodKind.MOVIE).all.single()))
        engine.length = 90_000
        engine.onEvent(VideoEngine.Event.PLAYING)
        engine.at = 75_000
        advanceTimeBy(11_000)
        assertEquals(75_000, model.begun(VodKind.MOVIE).single().position)
        engine.onEvent(VideoEngine.Event.ENDED)
        assertTrue(model.begun(VodKind.MOVIE).isEmpty())
        model.stopWatching()
    }

    @Test
    fun aNewPlaylistNeverGetsAnOldOnesNumberOrGuide() = runTest {
        val model = withList()
        val old = model.playlist!!.id
        model.removePlaylist(old)
        assertNull(model.addPlaylist(SavedPlaylist(0, "L", SavedPlaylist.TYPE_M3U, url = "http://h.example/list.m3u")))
        settle()
        assertTrue(model.playlist!!.id > old)
        assertTrue("content-${model.playlist!!.id}.json" in files.files)
        assertTrue("content-$old.json" !in files.files)

        // Another address that cannot be reached: the guide before is not shown as its own, also after a restart.
        val one = model.index.all.single()
        assertEquals(2, model.guide.programmes(one.streamUrl).size)
        model.setGuide(model.playlist!!.id, "http://gone.example/g.xml", 0)
        settle()
        assertTrue(model.guide.programmes(one.streamUrl).isEmpty())
        val again = model()
        settle()
        assertTrue(again.guide.programmes(one.streamUrl).isEmpty())
    }

    @Test
    fun aBackupComesBackOnAnotherPhone() = runTest {
        val model = withList()
        model.toggleFavorite(model.index.all.single())
        model.addCamera("Door", "rtsp://u:p@10.0.0.2/s")
        model.setSubtitleLanguage("tr")
        for (password in listOf("", "Şifre 1")) {
            model.saveBackup(password)
            settle()
            val (name, text) = device.shared!!
            assertTrue(name.startsWith("elm-iptv-2026-11-") && name.endsWith(".json"), name)
            assertEquals(password.isEmpty(), "list.m3u" in text)

            files.files.clear()
            val other = model()
            if (password.isNotEmpty()) {
                assertFailsWith<BackupPasswordNeeded> { other.restoreBackup(text, "") }
                other.restoreBackup(text, "wrong")
                assertTrue(other.data.playlists.isEmpty())
            }
            other.restoreBackup(text, password)
            settle()
            assertEquals(listOf("m3u", "cameras"), other.data.playlists.map { it.type })
            assertEquals(listOf("One"), other.favorites().map { it.name })
            assertEquals("tr", other.data.settings.subtitleLanguage)
            assertEquals("Door", other.cameras().single().name)
            // Once more adds nothing.
            other.restoreBackup(text, password)
            assertEquals(2, other.data.playlists.size)
            assertEquals(1, other.data.favorites.values.first().size)
        }
        model.restoreBackup("""{"format":"elm-iptv-backup-encrypted","iterations":2000000000,"salt":"","iv":"","data":""}""", "x")
        assertNotNull(model.message)
    }

    @Test
    fun anXtreamAccountsFilmsAreAskedForWhenOpened() = runTest {
        http.answers["action=get_live_categories"] = "[]"
        http.answers["action=get_live_streams"] = """[{"name":"Spor 1","stream_id":11}]"""
        http.answers["action=get_vod_categories"] = """[{"category_id":"1","category_name":"Yeni"}]"""
        http.answers["action=get_vod_streams"] = """[{"name":"Film","stream_id":5,"category_id":"1","container_extension":"mkv"}]"""
        http.answers["player_api.php"] = """{"user_info":{"auth":1,"username":"u"}}"""
        val model = model()
        model.addPlaylist(SavedPlaylist(0, "x", SavedPlaylist.TYPE_XTREAM, server = "x.example", username = "u", password = "geheim"))
        settle()
        assertTrue(http.requests.none { "get_vod" in it })
        model.loadVod(VodKind.MOVIE)
        settle()
        val film = model.vod.getValue(VodKind.MOVIE).all.single()
        model.watchFilm(Watching.Film(film))
        assertEquals("http://x.example/movie/u/geheim/5.mkv", engine.opened.last())
        model.stopWatching()
        // An unreachable server says so and can be asked again.
        http.answers.clear()
        model.loadVod(VodKind.SERIES)
        settle()
        assertNotNull(model.vodProblem[VodKind.SERIES])
        assertFalse("geheim" in model.vodProblem.getValue(VodKind.SERIES))
    }
}
