package io.github.ta3hrj.elm.desktop

import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.EpgProgramme
import io.github.ta3hrj.elm.core.Episode
import io.github.ta3hrj.elm.core.VodItem
import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.desktop.data.AppData
import io.github.ta3hrj.elm.desktop.data.Backup
import io.github.ta3hrj.elm.desktop.data.Catalog
import io.github.ta3hrj.elm.desktop.data.DesktopSettings
import io.github.ta3hrj.elm.desktop.data.OwnList
import io.github.ta3hrj.elm.desktop.data.Personal
import io.github.ta3hrj.elm.desktop.data.PlaylistContent
import io.github.ta3hrj.elm.desktop.data.Profile
import io.github.ta3hrj.elm.desktop.data.RecordRule
import io.github.ta3hrj.elm.desktop.data.Recording
import io.github.ta3hrj.elm.desktop.data.SavedPlaylist
import io.github.ta3hrj.elm.desktop.data.SchedulePlan
import io.github.ta3hrj.elm.desktop.data.Storage
import io.github.ta3hrj.elm.desktop.data.VodFlag
import io.github.ta3hrj.elm.desktop.data.WatchItem
import io.github.ta3hrj.elm.desktop.player.ExternalPlayer
import io.github.ta3hrj.elm.desktop.player.PlayerKeys
import io.github.ta3hrj.elm.desktop.player.SubtitleLook
import io.github.ta3hrj.elm.desktop.player.Vlc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.event.KeyEvent

/** Films, series, series recording and the other player. */
class WatchingTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun state(vararg live: Channel): AppState {
        val storage = Storage(tmp.newFolder())
        storage.save(AppData(playlists = listOf(SavedPlaylist(1, "A", SavedPlaylist.TYPE_M3U, url = "http://a.m3u")), settings = DesktopSettings(activePlaylistId = 1)))
        return AppState(storage, Catalog(OkHttpClient(), storage), CoroutineScope(Dispatchers.Unconfined)).also {
            it.content = PlaylistContent(live.toList(), null, emptyList())
        }
    }

    private fun film(id: String, category: String = "Aksiyon") = VodItem(VodKind.MOVIE, id, id, category, null, null, null, null, null)

    @Test
    fun `a film left halfway is under Continue until it ends, and can start again from the beginning`() {
        val s = state()
        val films = listOf(film("http://f/1"), film("http://f/2"))
        for (f in films) {
            s.playMovie(f)
            s.saveResume(s.playing!!, 600_000, 6_000_000)
        }
        assertEquals(films.reversed(), s.continueWatching(films))
        s.playMovie(films[0])
        assertEquals(600_000L, s.playing!!.startMs)
        s.playMovie(films[0], fromStart = true)
        assertEquals(0L, s.playing!!.startMs)
        // Without a known length only the end itself counts.
        s.saveResume(s.playing!!, 0, 0, ended = true)
        assertNull(s.resumeOf("http://f/1"))
        assertEquals(listOf(films[1]), s.continueWatching(films))
        s.clearHistory()
        assertTrue(s.continueWatching(films).isEmpty())
        assertNull(s.resumeOf("http://f/2"))
    }

    @Test
    fun `an episode leads to the next one, and the series stays under Continue until its last`() {
        val s = state()
        val series = VodItem(VodKind.SERIES, "7", "Dizi", "Dizi", null, null, null, null, null)
        val episodes = (1..2).map { Episode("http://e/$it", 1, it, "Bölüm $it", "mkv", null, null, null) }
        s.playEpisode(series, episodes[0], episodes.drop(1))
        val first = s.playing!!
        assertTrue(first.nextTitle!!.contains("Bölüm 2"))
        s.saveResume(first, 0, 0, ended = true)
        assertEquals(listOf(series), s.continueWatching(listOf(series)))
        first.playNext!!()
        assertEquals("http://e/2", s.playing!!.url)
        assertNull(s.playing!!.playNext)
        s.saveResume(s.playing!!, 0, 0, ended = true)
        assertTrue(s.continueWatching(listOf(series)).isEmpty())
    }

    @Test
    fun `film categories can be hidden and locked, and a kids profile never gets locked ones`() {
        val s = state()
        val films = listOf(film("a"), film("b", "Korku"), film("c", "XXX Adult"))
        s.updateSettings { it.copy(hideAdult = false) }
        s.setPin("1234")
        s.setVodFlag(VodFlag("movie", "Korku", locked = true))
        assertEquals(films, s.allowedVod(films))
        s.lockNow()
        assertEquals(listOf("Aksiyon", "Korku", "XXX Adult"), s.vodCategories(films))
        assertEquals(films.take(1), s.allowedVod(films))
        s.saveProfile(Profile(0, "Ali", kids = true))
        s.switchProfile(s.profiles().single { it.kids })
        assertEquals(listOf("Aksiyon"), s.vodCategories(films))
        s.enterPin("1234")
        s.switchProfile(Profile.MAIN)
        s.setVodFlag(s.vodFlag(VodKind.MOVIE, "Korku").copy(hidden = true))
        assertEquals(listOf("Aksiyon", "XXX Adult"), s.vodCategories(films))
        s.setVodFlag(VodFlag("movie", "Korku"))
        assertTrue(s.data.vodFlagsOf(1).isEmpty())
    }

    @Test
    fun `every coming episode of a series is planned once, and a cancelled one stays cancelled`() {
        val hour = 3_600_000L
        fun p(n: Int, title: String) = EpgProgramme("a", n * hour, (n + 1) * hour, title, null)
        val rule = RecordRule(1, "http://a", "A", "Dizi (12)")
        val guide = listOf(p(1, "Dizi (11)"), p(3, "Dizi (13)"), p(5, "Haberler"), p(7, "Dizi 14. Bölüm"))
        assertEquals(listOf(3 * hour, 7 * hour), SchedulePlan.newEpisodes(rule, guide, emptyList(), 2 * hour).map { it.start })
        val cancelled = Recording(1, 1, "http://a", "A", "Dizi (13)", 3 * hour, 4 * hour, state = Recording.CANCELLED)
        assertEquals(listOf(7 * hour), SchedulePlan.newEpisodes(rule, guide, listOf(cancelled), 2 * hour).map { it.start })
        assertEquals(2, SchedulePlan.newEpisodes(rule, guide, listOf(cancelled.copy(streamUrl = "http://b")), 2 * hour).size)
    }

    @Test
    fun `channels with an archive have a group, and a long pause goes on from the archive`() {
        val with = Channel("Arşivli", "Ulusal", "http://h/live/u/p/1.ts", catchupDays = 3, catchupType = "xc")
        val s = state(with, Channel("Arşivsiz", "Ulusal", "http://h/2"))
        val group = s.groups().filterIsInstance<ChannelGroup.Archive>().single()
        assertEquals(listOf(with), s.channels(group))
        val now = System.currentTimeMillis()
        assertNull(s.archiveFrom(with, now - 5_000, now))
        assertEquals(now - 60_000, s.archiveFrom(with, now - 60_000, now)?.start)
        assertNull(s.archiveFrom(Channel("Arşivsiz", "Ulusal", "http://h/2"), now - 60_000, now))
        assertTrue(state(Channel("x", "y", "http://z")).groups().none { it is ChannelGroup.Archive })
    }

    @Test
    fun `another player gets only addresses that are streams or files`() {
        val vlc = """C:\VLC\vlc.exe"""
        assertEquals(listOf(vlc, "--http-user-agent=UA", "http://h/a%20b%22"), ExternalPlayer.command(vlc, "http://h/a b\"", "UA", windows = true))
        assertEquals(listOf("/usr/bin/mpv", "--user-agent=UA", "rtsp://cam/1"), ExternalPlayer.command("/usr/bin/mpv", "rtsp://cam/1", "UA", windows = false))
        assertEquals(listOf("/usr/bin/other", "http://h/1"), ExternalPlayer.command("/usr/bin/other", "http://h/1", "UA", windows = false))
        assertNull("an option", ExternalPlayer.command(vlc, "--extraintf=http", "UA", windows = true))
        assertNull("a script", ExternalPlayer.command("""C:\x\run.bat""", "http://h/1", "UA", windows = true))
        assertNull(ExternalPlayer.command("", "http://h/1", "UA", windows = true))
        assertNull(ExternalPlayer.command(vlc, "http://h/1\n--x", "UA", windows = true))
    }

    @Test
    fun `number keys and the look of subtitles`() {
        assertEquals(0, PlayerKeys.digit(KeyEvent.VK_0))
        assertEquals(7, PlayerKeys.digit(KeyEvent.VK_NUMPAD7))
        assertNull(PlayerKeys.digit(KeyEvent.VK_A))
        assertTrue(SubtitleLook.options(1, 0, 0).isEmpty())
        assertEquals(listOf("--sub-text-scale=130", "--freetype-color=16769357", "--freetype-background-opacity=128"), SubtitleLook.options(2, 1, 1))
    }

    /** Only where VLC is installed: it must know the options, or subtitles would silently keep their look. */
    @Test
    fun `VLC starts with the look of subtitles`() {
        assumeTrue(Vlc.installed)
        val look = SubtitleLook.options(3, 1, 2)
        val factory = uk.co.caprica.vlcj.factory.MediaPlayerFactory(listOf("--quiet") + look)
        assertNotNull(factory.application().version())
        factory.release()
    }

    @Test
    fun `profiles, locked film categories and the new settings survive a backup`() {
        val kid = Profile(2, "Ali", kids = true, allowedLive = listOf("Çocuk", "Haber"), allowedMovies = emptyList())
        val data = AppData(
            playlists = listOf(SavedPlaylist(1, "A", SavedPlaylist.TYPE_M3U, url = "http://a.m3u")),
            settings = DesktopSettings(
                activePlaylistId = 1, networkCacheMs = 8_000, vodOrder = "RATING", autoRefreshHours = 24, resumeLastChannel = true,
                askProfileOnStart = true, subtitleSize = 3, subtitleColor = 1, subtitleBackground = 2,
            ),
            profiles = listOf(kid),
            profileData = mapOf(2L to Personal(favorites = mapOf(1L to listOf("http://1")), lists = mapOf(1L to listOf(OwnList("L", listOf("http://2")))), watchlist = mapOf(1L to listOf(WatchItem("movie", "9"))))),
            vodFlags = mapOf(1L to listOf(VodFlag("movie", "Korku", locked = true), VodFlag("series", "Gece", hidden = true))),
        )
        // Profile 2 is somebody else here: the restored one gets an id of its own.
        val here = AppData(profiles = listOf(Profile(2, "Ayşe")))
        val back = Backup.restore(Backup.build(data), here).data
        assertEquals(listOf(Profile(2, "Ayşe"), kid.copy(id = 3)), back.profiles)
        assertEquals(data.personal(2), back.personal(3))
        assertFalse(back.profileData.containsKey(2))
        assertEquals(data.vodFlags, back.vodFlags)
        assertEquals(data.settings, back.settings)
        assertEquals(back, Backup.restore(Backup.build(data), back).data)
    }
}
