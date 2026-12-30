package io.github.ta3hrj.elm.core

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectionTestTest {
    @Test
    fun measuresTheVideoBehindAnHlsPlaylist() = MockWebServer().use { server ->
        val asked = ArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(asked) { asked += request.path!! }
                return when (request.path) {
                    "/" -> MockResponse().setBody("ok")
                    "/live/u/p/1.m3u8" -> MockResponse().setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nhd/list.m3u8?t=1\n")
                    "/live/u/p/hd/list.m3u8?t=1" -> MockResponse().setBody("#EXTM3U\n#EXTINF:4,\n/seg/1.ts\n")
                    "/seg/1.ts" -> MockResponse().setBody(Buffer().write(ByteArray(300_000)))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val test = ConnectionTest(OkHttpFetcher(OkHttpClient()), "x")
        val result = runBlocking { test.run(server.url("/a/b").toString(), server.url("/live/u/p/1.m3u8").toString()) }
        assertNull(result.problem)
        assertNotNull(result.answerMs)
        assertTrue(result.mbps!! > 0)
        assertEquals(listOf("/", "/", "/", "/live/u/p/1.m3u8", "/live/u/p/hd/list.m3u8?t=1", "/seg/1.ts"), asked)

        val refused = runBlocking { test.run(server.url("/").toString(), server.url("/live/myname/mypass/2.ts").toString()) }
        assertNull(refused.mbps)
        assertTrue("404" in refused.problem!! && "mypass" !in refused.problem, refused.problem)
    }

    @Test
    fun aServerThatCannotBeReached() = runBlocking {
        val result = ConnectionTest(OkHttpFetcher(OkHttpClient()), "x").run("http://127.0.0.1:1/", "http://127.0.0.1:1/a.ts")
        assertNull(result.answerMs)
        assertNotNull(result.problem)
        Unit
    }
}
