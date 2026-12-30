package io.github.ta3hrj.elm.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.ta3hrj.elm.core.OnlineSubtitles
import io.github.ta3hrj.elm.core.OpenSubtitles
import io.github.ta3hrj.elm.core.SavedSubtitle
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class OnlineSubtitlesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("subtitle_test", Context.MODE_PRIVATE)
    private val dir = File(context.cacheDir, "subtitle_test")
    private val server = MockWebServer()

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        dir.deleteRecursively()
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun subtitles() = OnlineSubtitles(OpenSubtitles(OkHttpClient(), "K", "UA", server.url("/")), dir, SubtitleAccount(prefs))

    private fun answer(code: Int, body: String) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    @Test
    fun keepsTheFileItsTimingAndWhetherItIsOn() = runBlocking {
        val saved = SavedSubtitle("tr", "The Matrix | 1080p", "1\n00:00:01,000 --> 00:00:02,000\nçğ|ış\n", offsetMs = -750, enabled = false)
        subtitles().save("1|movie:5", saved)
        assertEquals(saved, subtitles().saved("1|movie:5"))
        assertNull(subtitles().saved("1|movie:6"))
        // The key may hold a stream address with a login.
        assertFalse(dir.list()!!.any { "movie" in it })
    }

    @Test
    fun signsInAgainWhenTheLoginRanOut() = runBlocking {
        answer(200, """{"token":"OLD"}""")
        subtitles().signIn("u", "p")
        answer(401, "{}")
        answer(200, """{"token":"NEW"}""")
        answer(200, """{"link":"${server.url("/f.srt")}","remaining":9}""")
        answer(200, "text")
        assertEquals(9, subtitles().download(1).remaining)
        server.takeRequest()
        assertEquals("Bearer OLD", server.takeRequest().getHeader("Authorization"))
        server.takeRequest()
        assertEquals("Bearer NEW", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun aWrongLoginIsNotKept() = runBlocking {
        answer(401, "{}")
        runCatching { subtitles().signIn("u", "wrong") }
        assertNull(subtitles().user.value)
    }

    @Test
    fun withoutAKeyThereIsNoSearch() = assertFalse(OnlineSubtitles(null, dir, SubtitleAccount(prefs)).available)
}
