package io.github.ta3hrj.elm.mobile

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppModelTest {
    private val files = FakeFiles()
    private val engine = FakeEngine()
    private var time = 1_000_000_000_000L
    private val list = m3u(
        Triple("TRT 1", "Ulusal", "http://h.example/live/u/p/1.ts"),
        Triple("ÇOCUK TV", "Çocuk", "http://h.example/live/u/p/2.ts"),
        Triple("Gece", "XXX +18", "http://h.example/live/u/p/3.ts"),
        Triple("Bir Film", "Film", "http://h.example/movie/u/p/4.mkv"),
        Triple("TRT Haber", "Haber", "http://h.example/live/u/p/5.ts"),
        Triple("TRT 1", "Ulusal", "http://h.example/live/u/p/1.ts"),
    )
    private val http = FakeHttp("list.m3u" to list)

    // A scope of its own: advanceUntilIdle does not wait for work in backgroundScope.
    private fun TestScope.model(): AppModel {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return AppModel(files, http, engine, FakeDevice(), JvmCipher, CoroutineScope(SupervisorJob() + dispatcher), dispatcher, now = { time })
    }

    private suspend fun AppModel.addList() = addPlaylist(SavedPlaylist(0, "Ev", SavedPlaylist.TYPE_M3U, url = "http://h.example/list.m3u"))

    @Test
    fun addsAPlaylistAndShowsItAgainWithoutDownloading() = runTest {
        val model = model()
        assertNull(model.addList())
        advanceUntilIdle()
        assertEquals(listOf("TRT 1", "ÇOCUK TV", "TRT Haber"), model.index.all.map { it.name })
        assertEquals(1, http.requests.size)

        http.answers.clear()
        val again = model()
        advanceUntilIdle()
        assertEquals("Ev", again.playlist?.name)
        assertEquals(3, again.index.all.size)
        assertEquals(1, http.requests.size)
        assertNull(again.message)
    }

    /** The welcome screen goes as soon as there is a playlist, and what it started ends with it. */
    @Test
    fun theScreenThatAddsAPlaylistMayGoBeforeItIsShown() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        lateinit var model: AppModel
        var screen: Job? = null
        val background = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (screen != null && model.playlist != null) screen?.cancel()
                dispatcher.dispatch(context, block)
            }
        }
        model = AppModel(files, http, engine, FakeDevice(), JvmCipher, CoroutineScope(SupervisorJob() + dispatcher), background, now = { time })
        val adding = launch(dispatcher) { model.addList() }
        screen = adding
        advanceUntilIdle()
        assertTrue(adding.isCancelled)
        assertEquals(3, model.index.all.size)
    }

    @Test
    fun aPlaylistThatDoesNotOpenIsNotKept() = runTest {
        val model = model()
        val problem = model.addPlaylist(SavedPlaylist(0, "x", SavedPlaylist.TYPE_XTREAM, server = "h2.example", username = "secretuser", password = "secretpass"))
        assertNotNull(problem)
        assertFalse("secretpass" in problem, problem)
        assertTrue(model.data.playlists.isEmpty())
    }

    @Test
    fun anOldListIsDownloadedAgainAndStaysWhenThatFails() = runTest {
        model().addList()
        advanceUntilIdle()
        time += 12 * 3_600_000L + 1
        http.answers.clear()
        val model = model()
        advanceUntilIdle()
        assertEquals(2, http.requests.size)
        assertEquals(3, model.index.all.size)
        assertNotNull(model.message)
        assertNull(model.busy)
    }

    @Test
    fun readsAnXtreamAccount() = runTest {
        http.answers["action=get_live_categories"] = """[{"category_id":"7","category_name":"Spor"}]"""
        http.answers["action=get_live_streams"] = """[{"num":1,"name":"Spor 1","stream_id":11,"category_id":"7"}]"""
        http.answers["player_api.php"] = """{"user_info":{"auth":1,"username":"u","exp_date":"1798761600"}}"""
        val model = model()
        assertNull(model.addPlaylist(SavedPlaylist(0, "x", SavedPlaylist.TYPE_XTREAM, server = "x.example:8080", username = "u", password = "p&1")))
        advanceUntilIdle()
        assertEquals("http://x.example:8080/live/u/p&1/11.ts", model.index.all.single().streamUrl)
        assertEquals(1798761600L, model.playlist?.expiresAt)
    }

    @Test
    fun favoritesRecentAndSearch() = runTest {
        val model = model()
        model.addList()
        val (trt, cocuk, haber) = model.index.all
        model.toggleFavorite(haber)
        model.toggleFavorite(trt)
        model.toggleFavorite(haber)
        assertEquals(listOf(trt), model.favorites())
        assertEquals(listOf(cocuk), model.index.search("cocuk"))
        assertEquals(listOf(trt, haber), model.index.search("trt"))
        assertEquals(listOf(haber), model.index.search("haber trt"))

        model.watch(trt, model.index.all)
        model.zap(-1)
        assertEquals(haber, (model.watching as? Watching.Live)?.channel)
        model.zap(+1)
        assertEquals(trt, (model.watching as? Watching.Live)?.channel)
        assertEquals(listOf(trt, haber), model.recent())
        model.stopWatching()
        advanceUntilIdle()

        val again = model()
        advanceUntilIdle()
        assertEquals(listOf("TRT 1"), again.favorites().map { it.name })
        assertEquals(listOf("TRT 1", "TRT Haber"), again.recent().map { it.name })
    }

    @Test
    fun removingAPlaylistRemovesWhatBelongsToIt() = runTest {
        val model = model()
        model.addList()
        model.toggleFavorite(model.index.all.first())
        model.removePlaylist(model.playlist!!.id)
        advanceUntilIdle()
        assertNull(model.playlist)
        assertTrue(model.index.all.isEmpty())
        assertEquals(setOf(AppModel.DATA_FILE), files.files.keys)
        assertFalse("h.example" in files.files.getValue(AppModel.DATA_FILE))
    }

    @Test
    fun adultCategoriesCanBeShown() = runTest {
        val model = model()
        model.addList()
        model.setHideAdult(false)
        advanceUntilIdle()
        assertTrue(model.index.groups.any { it.name == "XXX +18" })
    }

    @Test
    fun aDamagedFileIsKeptAndTheAppStarts() = runTest {
        files.write(AppModel.DATA_FILE, "{broken")
        assertNull(model().playlist)
        assertEquals("{broken", files.read("broken-" + AppModel.DATA_FILE))
    }
}
