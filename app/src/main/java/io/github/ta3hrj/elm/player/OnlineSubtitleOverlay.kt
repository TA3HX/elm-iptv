package io.github.ta3hrj.elm.player

import android.content.Context
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import io.github.ta3hrj.elm.core.SubtitleCue
import io.github.ta3hrj.elm.core.SubtitleText

/**
 * Draws downloaded subtitles over the picture. Handing the file to the player instead would mean opening
 * the stream again for every subtitle and every timing change, which many providers punish.
 */
@OptIn(UnstableApi::class)
internal class OnlineSubtitleOverlay(context: Context, playerView: PlayerView) {
    val view = SubtitleView(context)
    private var shown: List<SubtitleCue> = emptyList()

    var text: SubtitleText? = null
        set(value) {
            field = value
            if (value == null) draw(emptyList())
        }
    var offsetMs = 0L

    init {
        // Right above the stream's own subtitles and below the controls.
        val own = playerView.subtitleView
        val parent = own?.parent as? ViewGroup
        if (parent != null) {
            parent.addView(view, parent.indexOfChild(own) + 1, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    fun update(positionMs: Long) {
        val text = text ?: return
        draw(text.at(positionMs - offsetMs))
    }

    private fun draw(cues: List<SubtitleCue>) {
        if (cues == shown) return
        shown = cues
        // One block: separate cues would be drawn on top of each other.
        view.setCues(if (cues.isEmpty()) emptyList() else listOf(Cue.Builder().setText(cues.joinToString("\n") { it.text }).build()))
    }
}
