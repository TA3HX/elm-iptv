package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.MultiView

/** The player of one window. */
class PanePlayer(val engine: VideoEngine, val playback: Playback)

/** Opens [channel] beside the ones that are already on the screen. */
fun AppModel.addToMulti(channel: Channel) {
    val now = multi ?: MultiView()
    if (now.full) return
    if (watching != null) stopWatching()
    val next = now.add(channel)
    val engine = newEngine()
    engine.setBuffer(bufferMs)
    val player = PanePlayer(engine, Playback(engine, scope))
    players[next.panes.last().id] = player
    multi = next
    player.playback.onPlaying = { applySound() }
    player.playback.open(channel.streamUrl, userAgent(channel))
    noteRecent(channel)
    guard.touch()
    applySound()
}

fun AppModel.listenTo(pane: Int) {
    multi = multi?.select(pane)
    guard.touch()
    applySound()
}

fun AppModel.closePane(pane: Int) {
    players.remove(pane)?.playback?.close()
    multi = multi?.remove(pane)
    if (multi == null) guard.end() else applySound()
}

fun AppModel.closeMulti() {
    if (multi == null) return
    players.values.forEach { it.playback.close() }
    players.clear()
    multi = null
    guard.end()
}

/** One window is heard; VLC forgets it with every stream. */
private fun AppModel.applySound() {
    val view = multi ?: return
    view.panes.forEachIndexed { i, pane -> players[pane.id]?.engine?.setMuted(i != view.audible) }
}
