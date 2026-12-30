package io.github.ta3hrj.elm.core

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

/** The shared address code must encode logins exactly as OkHttp does, or a login that worked would stop working. */
class WebUrlTest {
    private val base = "http://host.example:8080/panel/"

    @Test
    fun encodesLikeOkHttp() {
        val values = (0x20..0x7e).map { "a${it.toChar()}b" } + listOf("çğış", "日本", "a%20b", "😀", "p@ss:w/rd?&=+#%")
        for (v in values) {
            assertEquals(base.toHttpUrl().newBuilder().addPathSegment(v).build().toString(), WebUrl.parse(base)!!.plus(v).toString())
            assertEquals(base.toHttpUrl().newBuilder().addQueryParameter("q", v).build().toString(), WebUrl.parse(base)!!.withQuery("q", v).toString())
        }
    }

    @Test
    fun readsPathsLikeOkHttp() {
        for (u in listOf("http://h.example", "https://h.example:443/a/b%20c/", "http://u:p@h.example/x.mp4?a=1#b", "http://[::1]:81/a")) {
            assertEquals(u, u.toHttpUrl().pathSegments, WebUrl.parse(u)!!.segments)
        }
    }
}
