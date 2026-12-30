package io.github.ta3hrj.elm.core

data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

/** The lines of a downloaded subtitle file (SubRip or WebVTT), looked up by playback position. */
class SubtitleText(cues: List<SubtitleCue>) {
    val cues: List<SubtitleCue> = cues.sortedBy { it.startMs }

    /** The latest end among a cue and all before it: tells how far back a line can still be on screen. */
    private val latestEnd = LongArray(this.cues.size).also { ends ->
        var latest = Long.MIN_VALUE
        this.cues.forEachIndexed { i, cue ->
            latest = maxOf(latest, cue.endMs)
            ends[i] = latest
        }
    }

    /** The lines on screen at [positionMs], in file order. */
    fun at(positionMs: Long): List<SubtitleCue> {
        var low = 0
        var high = cues.size
        while (low < high) {
            val middle = (low + high) / 2
            if (cues[middle].startMs <= positionMs) low = middle + 1 else high = middle
        }
        val found = ArrayList<SubtitleCue>(2)
        var i = low - 1
        while (i >= 0 && latestEnd[i] > positionMs) {
            if (cues[i].endMs > positionMs) found += cues[i]
            i--
        }
        return found.asReversed()
    }

    /** The lines as a clean SubRip file, for players that read files; the mark at the start says UTF-8. */
    fun toSrt(): String = buildString {
        append('\uFEFF')
        cues.forEachIndexed { i, cue ->
            append(i + 1).append('\n').append(stamp(cue.startMs)).append(" --> ").append(stamp(cue.endMs)).append('\n').append(cue.text).append("\n\n")
        }
    }

    private fun stamp(ms: Long) = "%02d:%02d:%02d,%03d".format(java.util.Locale.ROOT, ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)

    companion object {
        private val times = Regex("""(?:(\d+):)?(\d{1,2}):(\d{1,2})[,.](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{1,2})[,.](\d{1,3})""")
        private val tags = Regex("""</?[a-zA-Z][^>]*>""")
        private val styleCodes = Regex("""\{\\[^\}]*\}""")

        fun parse(file: String): SubtitleText {
            val lines = file.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
            val cues = ArrayList<SubtitleCue>()
            var i = 0
            while (i < lines.size) {
                val time = times.find(lines[i++]) ?: continue
                val text = ArrayList<String>(2)
                while (i < lines.size && lines[i].isNotBlank() && !times.containsMatchIn(lines[i])) text += lines[i++]
                // No blank line before the next entry: its number was read as text.
                if (i < lines.size && lines[i].isNotBlank() && text.lastOrNull()?.trim()?.toIntOrNull() != null) text.removeAt(text.lastIndex)
                val g = time.groupValues
                val start = millis(g[1], g[2], g[3], g[4])
                val end = millis(g[5], g[6], g[7], g[8])
                val shown = clean(text.joinToString("\n"))
                if (end > start && shown.isNotEmpty()) cues += SubtitleCue(start, end, shown)
            }
            return SubtitleText(cues)
        }

        private fun millis(h: String, m: String, s: String, fraction: String): Long =
            (((h.toLongOrNull() ?: 0L) * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + fraction.padEnd(3, '0').toLong()

        private fun clean(text: String): String = text
            .replace(styleCodes, "").replace(tags, "")
            .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
            .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }
}
