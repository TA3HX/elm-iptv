package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.WebUrl

/** Other players that open a stream given to them. */
enum class ExternalPlayer(val label: String, private val prefix: String) {
    VLC("VLC", "vlc-x-callback://x-callback-url/stream?url="),
    INFUSE("Infuse", "infuse://x-callback-url/play?url="),
    OUTPLAYER("Outplayer", "outplayer://x-callback-url/play?url=");

    fun address(stream: String): String = prefix + WebUrl.encode(stream)
}
