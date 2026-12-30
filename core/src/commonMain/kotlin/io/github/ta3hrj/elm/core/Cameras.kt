package io.github.ta3hrj.elm.core

/** An IP camera the user typed in: shown as a live channel. */
data class Camera(val name: String, val url: String)

/**
 * A camera list is kept in the app as M3U text (the same text a backup carries), so it plays like any other
 * list but is never downloaded from anywhere: the addresses stay on the device and the picture comes straight
 * from the camera (or a bridge such as go2rtc for cameras without RTSP).
 */
object Cameras {
    private val schemes = setOf("rtsp", "http", "https")

    fun group(): String = tx("Kameralar", "Cameras")

    fun toText(cameras: List<Camera>): String = buildString {
        append("#EXTM3U\n")
        val group = group()
        for (c in cameras) {
            append("#EXTINF:-1 group-title=\"").append(group).append("\",").append(oneLine(c.name)).append('\n')
            append(c.url.trim()).append('\n')
        }
    }

    fun fromText(text: String): List<Camera> =
        if (text.isBlank()) emptyList() else M3uParser.parse(text).map { Camera(it.name, it.streamUrl) }

    /** What is wrong with an address, or null when it can be added. */
    fun problem(url: String): String? {
        val u = url.trim()
        val scheme = u.substringBefore("://", "").lowercase()
        val host = u.substringAfter("://", "").substringAfterLast('@').substringBefore('/').substringBefore(':')
        return when {
            u.isEmpty() -> tx("Kamera adresini yazın.", "Type the camera's address.")
            scheme !in schemes -> tx("Adres rtsp://, http:// veya https:// ile başlamalı.", "The address must start with rtsp://, http:// or https://.")
            host.isEmpty() || u.any { it.isWhitespace() } -> tx("Adres geçerli değil.", "The address is not valid.")
            else -> null
        }
    }

    /** Adds a camera; an empty name becomes "Camera 3" and so on. */
    fun add(cameras: List<Camera>, name: String, url: String): List<Camera> =
        cameras + Camera(oneLine(name).ifBlank { tx("Kamera ", "Camera ") + (cameras.size + 1) }, url.trim())

    /** For the screen: the address without its login. */
    fun shown(c: Camera): String = Redact.text(c.url)

    private fun oneLine(name: String) = name.replace('\n', ' ').replace('\r', ' ').trim()
}
