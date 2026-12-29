package io.github.ta3hrj.elm.core

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class OpenSubtitlesTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        Lang.apply(Lang.Choice.ENGLISH)
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun client() = OpenSubtitles(OkHttpClient(), "KEY", "ELMIPTV v1", server.url("/api/v1/"))

    private fun item(id: Int, title: String, downloads: Int, fps: Double = 0.0, extra: String = "", files: Int = 1, release: String = "R$id") =
        """{"attributes":{"language":"tr","download_count":$downloads,"fps":$fps,"release":"$release"$extra,
            "feature_details":{"title":"$title","movie_name":"1999 - $title","year":1999},
            "files":[${(0 until files).joinToString { """{"file_id":${id * 10 + it},"file_name":"f"}""" }}]}}"""

    private fun answer(vararg items: String) = server.enqueue(MockResponse().setBody("""{"data":[${items.joinToString(",")}]}"""))

    @Test
    fun ranksTheRightFilmAndPictureRateFirst() = runBlocking {
        answer(
            item(1, "The Matrix Revisited", 9000),
            item(2, "The Matrix", 500, fps = 25.0),
            item(3, "The Matrix", 100, fps = 23.976),
            item(4, "The Matrix", 9000, extra = ""","machine_translated":true"""),
            item(5, "The Matrix", 9000, files = 2),
            item(6, "The Matrix", 9000, release = "Matrix.tr.forced"),
        )
        val found = client().search(SubtitleQuery("The Matrix", 1999), "TR", videoFps = 23.976f)
        assertEquals(listOf(30L, 20L, 60L, 40L, 10L), found.map { it.fileId })
        val request = server.takeRequest()
        assertEquals("/api/v1/subtitles?languages=tr&query=the%20matrix&year=1999", request.path)
        assertEquals("KEY", request.getHeader("Api-Key"))
        assertEquals("ELMIPTV v1", request.getHeader("User-Agent"))
    }

    @Test
    fun loosensTheSearchStepByStep() = runBlocking {
        answer()
        answer()
        answer(item(1, "Dune", 1))
        assertEquals(1, client().search(SubtitleQuery("Dune", 2020, tmdbId = 7), "en").size)
        assertEquals("/api/v1/subtitles?languages=en&tmdb_id=7", server.takeRequest().path)
        assertEquals("/api/v1/subtitles?languages=en&query=dune&year=2020", server.takeRequest().path)
        assertEquals("/api/v1/subtitles?languages=en&query=dune", server.takeRequest().path)
    }

    @Test
    fun episodesAskForSeasonAndNumber() = runBlocking {
        answer(item(1, "Dark", 1))
        client().search(SubtitleQuery("Dark", season = 1, episode = 2), "en")
        assertEquals("/api/v1/subtitles?episode_number=2&languages=en&query=dark&season_number=1", server.takeRequest().path)
    }

    @Test
    fun downloadsWithoutAccountAndKeepsTheKeyToTheService() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"link":"${server.url("/file/a.srt")}","remaining":4}"""))
        server.enqueue(MockResponse().setBody("1\n00:00:01,000 --> 00:00:02,000\nçğış\n"))
        val download = client().download(12)
        assertEquals(4, download.remaining)
        assertTrue("çğış" in download.text)
        val ask = server.takeRequest()
        assertNull(ask.getHeader("Authorization"))
        assertEquals("""{"file_id":12,"sub_format":"srt"}""", ask.body.readUtf8())
        assertNull(server.takeRequest().getHeader("Api-Key"))
    }

    @Test
    fun loginIsOnlySentToTheService() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"token":"T","base_url":"evil.example.com","user":{"allowed_downloads":20}}"""))
        val session = client().login("u", "p")
        assertEquals(20, session.dailyDownloads)
        server.enqueue(MockResponse().setBody("""{"link":"${server.url("/a.srt")}"}"""))
        server.enqueue(MockResponse().setBody("x"))
        client().download(1, session)
        server.takeRequest()
        assertEquals("Bearer T", server.takeRequest().getHeader("Authorization"))
    }

    private fun reasonOf(code: Int, body: String): SubtitleException {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
        try {
            runBlocking { client().download(1) }
        } catch (e: SubtitleException) {
            return e
        }
        fail("no error for $code")
        throw AssertionError()
    }

    @Test
    fun saysWhyItFailed() {
        val quota = reasonOf(406, """{"message":"quota","reset_time_utc":"2026-12-29T23:59:59.999Z"}""")
        assertEquals(SubtitleException.Reason.QUOTA, quota.reason)
        assertTrue(quota.message!!, "23:59 UTC" in quota.message!!)
        assertEquals(SubtitleException.Reason.LOGIN, reasonOf(401, "{}").reason)
        assertEquals(SubtitleException.Reason.OTHER, reasonOf(503, "<html>").reason)
        server.shutdown()
        assertEquals(SubtitleException.Reason.NETWORK, runCatching { runBlocking { client().download(1) } }.exceptionOrNull().let { (it as SubtitleException).reason })
    }
}
