package io.github.ta3hrj.elm.core

/** What a stream address allows, by its scheme. */
object StreamUrls {
    private fun scheme(url: String): String = url.trim().substringBefore("://", "").lowercase()

    /** An RTSP address, such as an IP camera's (`rtsp://user:pass@192.168.1.20:554/stream`). */
    fun isRtsp(url: String): Boolean = scheme(url) == "rtsp"

    /**
     * Recording and the archive download the stream over HTTP; other schemes (RTSP, RTMP, UDP…) only play.
     * A local file path (no scheme) is not a live stream either.
     */
    fun isHttp(url: String): Boolean = scheme(url).let { it == "http" || it == "https" }
}
