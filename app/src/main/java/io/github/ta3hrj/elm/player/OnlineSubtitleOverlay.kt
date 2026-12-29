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

/** Languages offered for the search: the app's own first, then its other one, then the common ones by name. */
internal fun subtitleLanguages(appLanguage: String, locale: java.util.Locale): List<Pair<String, String>> {
    val all = listOf(
        "tr", "en", "ar", "az-az", "bg", "bs", "cs", "da", "de", "el", "es", "et", "fa", "fi", "fr", "he", "hi", "hr", "hu", "id", "it", "ja", "ka",
        "kk", "ko", "ku", "lt", "lv", "mk", "nl", "no", "pl", "pt-br", "pt-pt", "ro", "ru", "sk", "sl", "sq", "sr", "sv", "th", "uk", "vi", "zh-cn", "zh-tw",
    )
    val collator = java.text.Collator.getInstance(locale)
    val (first, rest) = all.map { it to subtitleLanguageName(it, locale) }.partition { it.first == "tr" || it.first == "en" }
    return first.sortedByDescending { it.first == appLanguage } + rest.sortedWith { a, b -> collator.compare(a.second, b.second) }
}

internal fun subtitleLanguageName(code: String, locale: java.util.Locale): String {
    val tag = java.util.Locale.forLanguageTag(code)
    // The country only says something where there are two of a language.
    val name = if (code.startsWith("pt-") || code.startsWith("zh-")) tag.getDisplayName(locale) else tag.getDisplayLanguage(locale)
    return name.ifBlank { code }.replaceFirstChar { it.titlecase(locale) }
}

/** "+0,5 s": positive shows the lines later. */
internal fun subtitleOffsetLabel(ms: Long, locale: java.util.Locale): String =
    if (ms == 0L) "0" else "%+.2f".format(locale, ms / 1000.0).trimEnd('0').trimEnd(',', '.')
