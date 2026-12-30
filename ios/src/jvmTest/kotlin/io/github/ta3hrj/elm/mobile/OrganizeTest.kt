package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.core.VodOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Profiles, PIN, hiding, own lists, order, reminders, several channels at once and the full backup. */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganizeTest {
    private var files = FakeFiles()
    private val engine = FakeEngine()
    private val device = FakeDevice()
    private val panes = ArrayList<FakeEngine>()

    /** 2026-11-08 21:30 in Istanbul. */
    private var time = 1_794_162_600_000L
    private val http = FakeHttp(
        "list.m3u" to """
            #EXTM3U url-tvg="http://h.example/guide.xml"
            #EXTINF:-1 tvg-chno="7" catchup="append" catchup-days="3" catchup-source="?utc={utc}" group-title="News",Beta
            http://h.example/b.m3u8
            #EXTINF:-1 tvg-chno="3" group-title="News",Alpha
            http://h.example/a.m3u8
            #EXTINF:-1 group-title="Kids",Cartoon
            http://h.example/c.m3u8
            #EXTINF:-1 group-title="XXX Adult",Night
            http://h.example/n.m3u8
            #EXTINF:-1 group-title="Films",B Film (2021)
            http://h.example/movie/u/p/7.mp4
            #EXTINF:-1 group-title="Films",A Film (1999)
            http://h.example/movie/u/p/8.mp4
        """.trimIndent(),
        "guide.xml" to """<tv><channel id="beta"><display-name>Beta</display-name></channel><channel id="zed"><display-name>Zed</display-name></channel>
            <programme channel="beta" start="20261108210000 +0300" stop="20261108220000 +0300"><title>Now</title></programme>
            <programme channel="beta" start="20261108220000 +0300" stop="20261108230000 +0300"><title>Later</title></programme>
            <programme channel="zed" start="20261108210000 +0300" stop="20261108230000 +0300"><title>Zed now</title></programme></tv>""",
    )

    private fun TestScope.model(): AppModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return AppModel(files, http, engine, device, JvmCipher, CoroutineScope(SupervisorJob() + dispatcher), dispatcher, newEngine = { FakeEngine().also(panes::add) }, updateUrl = "https://u.example/latest.json", now = { time })
    }

    private suspend fun TestScope.withList(): AppModel = model().also {
        assertNull(it.addPlaylist(SavedPlaylist(0, "L", SavedPlaylist.TYPE_M3U, url = "http://h.example/list.m3u")))
        settle()
    }

    private fun TestScope.settle() {
        advanceTimeBy(100)
        runCurrent()
    }

    private val AppModel.names get() = index.all.map { it.name }

    @Test
    fun hidingAndShowingChannelsAndCategories() = runTest {
        val model = withList()
        assertEquals(listOf("Beta", "Alpha", "Cartoon"), model.names)
        model.hideChannel(model.index.all[1])
        model.setGroup(Scopes.LIVE, "Kids", hidden = true)
        model.loadVod(VodKind.MOVIE)
        settle()
        model.setGroup(Scopes.MOVIE, "Films", hidden = true)
        settle()
        assertEquals(listOf("Beta"), model.names)
        assertTrue(model.vod.getValue(VodKind.MOVIE).groups.isEmpty())

        val again = model()
        settle()
        assertEquals(listOf("Beta"), again.names)
        again.showChannel("http://h.example/a.m3u8")
        again.setGroup(Scopes.LIVE, "Kids", hidden = false)
        settle()
        assertEquals(listOf("Beta", "Alpha", "Cartoon"), again.names)
        // Nothing is kept about a category that has no flag any more.
        assertEquals(listOf("Films"), again.data.flagsOf(again.playlist!!.id).map { it.name })
    }

    @Test
    fun aLockedCategoryOpensWithThePinOnly() = runTest {
        val model = withList()
        model.setPin("1234")
        model.setGroup(Scopes.LIVE, "Kids", locked = true)
        model.setHideAdult(false)
        settle()
        assertEquals(4, model.names.size)
        model.lockNow()
        assertTrue(model.index.all.isEmpty())
        settle()
        assertEquals(listOf("Beta", "Alpha"), model.names)
        assertEquals(listOf("Kids", "XXX Adult"), model.index.groups.filter { it.locked }.map { it.name })
        assertTrue(model.index.search("cartoon").isEmpty())

        var opened = false
        model.askPin { opened = true }
        assertNotNull(model.pinRequest)
        repeat(Pin.FREE_ATTEMPTS) { assertNotNull(model.enterPin("0000")) }
        // Now even the right one has to wait.
        assertNotNull(model.enterPin("1234"))
        time += Pin.FIRST_WAIT_MS + 1
        assertNull(model.enterPin("1234"))
        model.pinRequest?.invoke()
        settle()
        assertTrue(opened)
        assertEquals(4, model.names.size)

        // A restart, and five minutes away from the app, lock it again.
        assertFalse(model().unlocked)
        model.background()
        time += AppModel.LOCK_AFTER_MS + 1
        model.foreground()
        assertFalse(model.unlocked)
        assertFalse("1234" in files.files.getValue(AppModel.DATA_FILE))
    }

    @Test
    fun everyProfileHasItsOwnThingsAndKidsSeeLess() = runTest {
        val model = withList()
        model.setPin("1234")
        model.setHideAdult(false)
        model.toggleFavorite(model.index.all.first())
        model.saveProfile(Profile(0, " Kid ", kids = true, allowedLive = listOf("Kids", "XXX Adult")))
        val kid = model.profiles().last()
        assertEquals("Kid", kid.name)
        model.switchProfile(kid)
        settle()
        assertEquals(listOf("Cartoon"), model.names)
        assertTrue(model.favorites().isEmpty())
        assertTrue(model.settingsNeedPin)
        model.watch(model.index.all.single(), model.index.all)
        model.stopWatching()

        // Leaving it needs the PIN.
        model.switchProfile(Profile.MAIN)
        assertEquals(kid.id, model.profile.id)
        assertNull(model.enterPin("1234"))
        model.pinRequest!!.invoke()
        settle()
        assertEquals(Profile.MAIN_ID, model.profile.id)
        assertEquals(listOf("Beta"), model.favorites().map { it.name })
        assertTrue(model.recent().isEmpty())

        model.deleteProfile(kid)
        assertTrue(model.data.profileData.isEmpty())
    }

    @Test
    fun theProfileIsAskedForWhenTheAppStarts() = runTest {
        val model = withList()
        model.saveProfile(Profile(0, "Two"))
        model.setSettings { it.copy(askProfileOnStart = true, resumeLastChannel = true) }
        model.switchProfile(model.profiles().last())
        settle()
        model.watch(model.index.all[1], model.index.all)
        model.stopWatching()
        settle()
        engine.opened.clear()

        val again = model()
        settle()
        assertTrue(again.choosingProfile)
        assertTrue(engine.opened.isEmpty())
        again.switchProfile(again.profile)
        settle()
        // Then the last channel of that profile opens.
        assertEquals("http://h.example/a.m3u8", engine.opened.single())
        again.stopWatching()
    }

    @Test
    fun ownListsAndTheirOrder() = runTest {
        val model = withList()
        val (beta, alpha, cartoon) = model.index.all
        for (c in listOf(beta, alpha, cartoon)) {
            model.toggleFavorite(c)
            model.addToList("Evening", c)
        }
        // Counts what is seen: a hidden channel between them does not stop the move.
        model.hideChannel(alpha)
        settle()
        model.move(null, cartoon, -1)
        model.move("Evening", cartoon, -1)
        assertEquals(listOf("Cartoon", "Beta"), model.favorites().map { it.name })
        model.showChannel(alpha.streamUrl)
        settle()
        assertEquals(listOf("Cartoon", "Alpha", "Beta"), model.favorites().map { it.name })
        assertTrue(model.renameList("Evening", "Night"))
        model.newList("Other")
        assertFalse(model.renameList("Night", "Other"))
        model.removeFromList("Night", beta)
        assertEquals(listOf("Cartoon", "Alpha"), model.channelsOf(model.ownLists().first()).map { it.name })
        model.deleteList("Night")
        assertEquals(listOf("Other"), model.ownLists().map { it.name })
        model.move(null, beta, +1)
    }

    @Test
    fun listsCanBeSorted() = runTest {
        val model = withList()
        model.setLists { it.copy(channelOrder = ListOrder.NUMBER, groupOrder = ListOrder.NAME, vodOrder = VodOrder.NAME) }
        model.loadVod(VodKind.MOVIE)
        settle()
        assertEquals(listOf("Alpha", "Beta", "Cartoon"), model.names)
        assertEquals(listOf("Kids", "News"), model.index.groups.map { it.name })
        assertEquals(listOf("A Film (1999)", "B Film (2021)"), model.vod.getValue(VodKind.MOVIE).all.map { it.name })
        assertEquals("Beta", model.index.search("7").first().name)
    }

    @Test
    fun aGuideChannelIsChosenByHand() = runTest {
        val model = withList()
        val alpha = model.index.all[1]
        assertEquals(mapOf("beta" to "Beta", "zed" to "Zed"), model.guideSources)
        assertTrue(model.guide.programmes(alpha.streamUrl).isEmpty())
        model.setGuideLink(alpha, "zed")
        settle()
        assertEquals("Zed now", model.guide.now(alpha.streamUrl, time)?.title)
        model.setGuideLink(model.index.all.first(), "")
        settle()
        assertTrue(model.guide.programmes(model.index.all.first().streamUrl).isEmpty())
        model.setGuideLink(model.index.all.first(), null)
        settle()
        assertEquals("Now", model.guide.now(model.index.all.first().streamUrl, time)?.title)
    }

    @Test
    fun remindsAndOpensTheChannel() = runTest {
        val model = withList()
        val beta = model.index.all.first()
        val later = model.guide.programmes(beta.streamUrl).last()
        device.allowsReminders = false
        model.toggleReminder(beta, later)
        assertTrue(model.data.reminders.isEmpty())
        device.allowsReminders = true
        model.toggleReminder(beta, later)
        val reminder = model.data.reminders.single()
        assertEquals(later.start - 60_000, device.reminders[reminder.id])
        model.toggleReminder(beta, later)
        assertTrue(model.data.reminders.isEmpty() && device.reminders.isEmpty())
        model.toggleReminder(beta, later)
        val id = model.data.reminders.single().id
        settle()

        // Touched while the app was closed: opens once the channels are there.
        val again = model()
        again.openReminder(id)
        settle()
        assertEquals(beta.streamUrl, (again.watching as? Watching.Live)?.channel?.streamUrl)
        assertTrue(again.data.reminders.isEmpty())
        again.stopWatching()
    }

    @Test
    fun severalChannelsAtOnceAndOneIsHeard() = runTest {
        val model = withList()
        val (beta, alpha, cartoon) = model.index.all
        model.watch(beta, model.index.all)
        model.addToMulti(beta)
        assertNull(model.watching)
        model.addToMulti(alpha)
        panes.forEach { it.onEvent(VideoEngine.Event.PLAYING) }
        assertEquals(listOf(true, false), panes.map { it.silent })
        model.listenTo(model.multi!!.panes.first().id)
        assertEquals(listOf(false, true), panes.map { it.silent })
        model.addToMulti(cartoon)
        model.addToMulti(cartoon)
        model.addToMulti(cartoon)
        assertEquals(4, panes.size)
        model.closePane(model.multi!!.panes.first().id)
        assertEquals(1, panes.first().closed)
        model.background()
        assertTrue(panes.all { it.closed > 0 })
        model.foreground()
        assertEquals(listOf(1, 2, 2, 2), panes.map { it.opened.size })
        // Another channel opened from a reminder takes the whole screen.
        model.watch(beta, listOf(beta))
        assertNull(model.multi)
        assertTrue(model.players.isEmpty())
        model.stopWatching()
    }

    @Test
    fun asksWhetherSomebodyStillWatches() = runTest {
        val model = withList()
        model.watch(model.index.all.first(), model.index.all)
        engine.onEvent(VideoEngine.Event.PLAYING)
        advanceTimeBy(4 * 3_600_000L + 1)
        assertTrue(model.guard.asking)
        model.guard.touch()
        assertFalse(model.guard.asking)
        advanceTimeBy(4 * 3_600_000L + Guard.ANSWER_MS + 2)
        assertNull(model.watching)
        assertFalse(model.guard.asking)

        model.watch(model.index.all.first(), model.index.all)
        model.guard.sleepIn(15)
        assertEquals(time + 15 * 60_000, model.guard.sleepAt)
        advanceTimeBy(15 * 60_000L + 1)
        assertNull(model.watching)
        assertNull(model.guard.sleepAt)
    }

    @Test
    fun aLongPauseGoesOnFromTheArchive() = runTest {
        val model = withList()
        val beta = model.index.all.first()
        model.watch(beta, model.index.all)
        engine.onEvent(VideoEngine.Event.PLAYING)
        val from = time
        model.togglePause()
        time += 5 * 60_000
        model.togglePause()
        assertEquals("http://h.example/b.m3u8?utc=${from / 1000}", engine.opened.last())
        assertTrue(model.watching is Watching.Archive)
        assertEquals("Now", model.fromStart(beta)?.title)

        // Without an archive it goes on live, and so does a short pause.
        model.watch(model.index.all[1], model.index.all)
        engine.onEvent(VideoEngine.Event.PLAYING)
        model.togglePause()
        time += 5 * 60_000
        model.togglePause()
        assertEquals("http://h.example/a.m3u8", engine.opened.last())
        model.stopWatching()
    }

    @Test
    fun speedDelayAndOtherPlayers() = runTest {
        val model = withList()
        model.setAudioDelay(9_999)
        assertEquals(AppModel.AUDIO_DELAY_MAX_MS, engine.delay)
        model.watchArchive(model.index.all.first(), model.guide.programmes(model.index.all.first().streamUrl).first())
        model.changeSpeed(1.5f)
        engine.delay = 0
        engine.speed = 1f
        engine.onEvent(VideoEngine.Event.PLAYING)
        assertEquals(1.5f to 500, engine.speed to engine.delay)
        device.hasApps = false
        model.openExternally(ExternalPlayer.VLC)
        assertNotNull(model.watching)
        assertTrue("VLC" in model.message!!)
        device.hasApps = true
        model.openExternally(ExternalPlayer.INFUSE)
        assertTrue(device.opened.last().startsWith("infuse://x-callback-url/play?url=http%3A%2F%2Fh.example%2Fb.m3u8%3Futc%3D"), device.opened.last())
        assertNull(model.watching)
        assertEquals(1f, engine.speed)
    }

    @Test
    fun changesAPlaylistOnlyWhenTheNewOneOpens() = runTest {
        val model = withList()
        val p = model.playlist!!
        model.toggleFavorite(model.index.all.first())
        assertNotNull(model.editPlaylist(p.copy(url = "http://gone.example/x")))
        assertEquals(p.url, model.playlist!!.url)
        http.answers["other"] = m3u(Triple("New", "G", "http://h.example/new"), Triple("Beta", "G", "http://h.example/b.m3u8"))
        assertNull(model.editPlaylist(p.copy(name = "M", url = "http://h.example/other", userAgent = "x")))
        settle()
        assertEquals("M", model.playlist!!.name)
        assertEquals(listOf("New", "Beta"), model.names)
        assertEquals(listOf("Beta"), model.favorites().map { it.name })
    }

    @Test
    fun tellsOfANewVersionOnce() = runTest {
        http.answers["latest.json"] = """{"version":"99.0.0","apk":"x"}"""
        val model = withList()
        model.checkVersion()
        settle()
        assertEquals("99.0.0", model.newVersion)
        model.postponeVersion()
        time += 25 * 3_600_000L
        model.checkVersion()
        settle()
        assertNull(model.newVersion)
        time += 3 * 86_400_000L
        model.checkVersion()
        settle()
        assertEquals("99.0.0", model.newVersion)
    }

    @Test
    fun problemsAreKeptWithoutLogins() = runTest {
        val model = withList()
        model.problems.add("Playing failed: http://h.example/live/myuser/mypass/1.ts")
        val line = model().problems.lines.first()
        assertTrue("Playing failed" in line)
        assertFalse("mypass" in line, line)
    }

    @Test
    fun theBackupHasEverythingAndKeepsTheSharedFormat() = runTest {
        val model = withList()
        val (beta, alpha) = model.index.all
        model.setPin("1234")
        model.saveProfile(Profile(0, "Kid", kids = true, allowedLive = listOf("Kids", "News"), allowedMovies = emptyList()))
        val kid = model.profiles().last()
        model.addToList("Mine", beta)
        model.hideChannel(alpha)
        model.setGroup(Scopes.LIVE, "Kids", locked = true)
        model.setGroup(Scopes.MOVIE, "Films", hidden = true)
        model.setGuideLink(beta, "zed")
        model.setLists { it.copy(channelOrder = ListOrder.NAME, vodOrder = VodOrder.RATING) }
        model.setSettings { it.copy(idleHours = 0, subtitleSize = 3, bufferSize = 2, audioDelayMs = -100) }
        model.switchProfile(kid)
        settle()
        model.toggleFavorite(model.index.all.first { it.name == "Beta" })
        model.saveBackup("")
        settle()
        val text = device.shared!!.second

        // As the TV version reads it: chosen categories are one text with a line each.
        val root = Json.parseToJsonElement(text).jsonObject
        val profile = root.getValue("profiles").jsonArray.last().jsonObject
        assertEquals("Kids\nNews", profile.getValue("allowedLive").jsonPrimitive.content)
        assertEquals("", profile.getValue("allowedMovies").jsonPrimitive.content)
        assertEquals("null", profile.getValue("allowedSeries").toString())
        assertEquals("NAME", root.getValue("settings").jsonObject.getValue("channel_order").jsonPrimitive.content)

        files = FakeFiles()
        val other = model()
        other.restoreBackup(text, "")
        settle()
        assertFalse(other.unlocked)
        assertNull(other.enterPin("1234"))
        settle()
        assertEquals(listOf("Beta"), other.channelsOf(other.ownLists().single()).map { it.name })
        assertEquals(listOf("Beta", "Cartoon"), other.names)
        assertEquals("Zed now", other.guide.now(beta.streamUrl, time)?.title)
        val s = other.data.settings
        assertEquals(listOf(0, 3, 2, -100), listOf(s.idleHours, s.subtitleSize, s.bufferSize, s.audioDelayMs))
        assertEquals(VodOrder.RATING, s.vodOrder)
        val restored = other.profiles().last()
        assertEquals(kid.copy(id = restored.id), restored)
        assertEquals(listOf(beta.streamUrl), other.data.personal(restored.id).favorites.values.single())
        // Once more adds nothing.
        other.restoreBackup(text, "")
        settle()
        assertEquals(1, other.data.profiles.size)
        assertEquals(1, other.ownLists().single().channels.size)
    }
}
