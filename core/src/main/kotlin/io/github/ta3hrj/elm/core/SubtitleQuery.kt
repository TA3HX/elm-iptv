package io.github.ta3hrj.elm.core

/** What to look for: a film by name (and year), or an episode by series name, season and number. */
data class SubtitleQuery(
    val name: String,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    /** The Movie Database id of the film (for episodes: of the series), when the provider tells it. */
    val tmdbId: Int? = null,
) {
    val isEpisode: Boolean get() = season != null && episode != null

    val label: String get() = when {
        isEpisode -> "$name S%02dE%02d".format(java.util.Locale.ROOT, season, episode)
        year != null -> "$name ($year)"
        else -> name
    }

    companion object {
        // "TR | ", "TR: ", "4K-TR - ", "[TR] ": the language or quality marks providers put before the name.
        private val prefix = Regex("""^\s*(?:[\[(|]\s*(?:4K[ -]?)?(?:[A-Z]{2,3}|4K)(?:[ -]?4K)?\s*[\])|]\s*|(?:4K[-/ ])?[A-Z]{2,3}\s*(?:\||(?<!IT):|\s-\s)\s*|4K\s*[|:-]\s*)""")
        private val bracketYear = Regex("""[(\[]\s*((?:19|20)\d{2})\s*[)\]]""")
        // Not at the start: "(500) Days of Summer", "[REC]".
        private val brackets = Regex("""(?<=\S)\s*[(\[][^)\]]*[)\]]""")
        private val episodeMark = Regex("""\bS(\d{1,2})\s*[.\-_ ]?\s*[EB](\d{1,3})\b.*$""", RegexOption.IGNORE_CASE)
        private val quality = Regex(
            """\b(?:2160p|1080[pi]|720p|480p|4K|UHD|FHD|HDR10\+?|HDR|HEVC|[xh]\.?26[45]|BluRay|BDRip|BRRip|WEB-?DL|WEBRip|HDTV|DVDRip|HDCAM|dublaj|altyaz[ıi]l[ıi]|dual|multi)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val spaces = Regex("""\s+""")
        // The player's second line for an episode: "Series · S1 B2" (Turkish) or "Series · S1 E2".
        private val seriesLine = Regex("""^(.*) · S(\d+) [BE](\d+)$""")
        private val filmLine = Regex("""^Film · ((?:19|20)\d{2})""")

        /** From a provider's name for a film: "TR | The Matrix (1999) 4K" is The Matrix, 1999. */
        fun parse(title: String): SubtitleQuery {
            var name = title
            while (true) {
                val next = name.replaceFirst(prefix, "")
                if (next == name || next.isBlank()) break
                name = next
            }
            // Release-style names: "The.Matrix.1999.1080p".
            if (' ' !in name.trim()) name = name.replace('.', ' ').replace('_', ' ')
            val year = bracketYear.find(name)?.groupValues?.get(1)?.toInt()
            val mark = episodeMark.find(name)?.takeIf { it.range.first > 0 }
            if (mark != null) name = name.substring(0, mark.range.first)
            name = name.replace(brackets, " ").replace(quality, " ").replace(spaces, " ").trim(' ', '-', '|', ':', '.')
            return SubtitleQuery(
                name = name.ifEmpty { title.trim() },
                year = year,
                season = mark?.groupValues?.get(1)?.toInt(),
                episode = mark?.groupValues?.get(2)?.toInt(),
            )
        }

        /** From what the player shows: [title], and [line] below it ("Film · 1999" or "Series · S1 E2"). */
        fun of(title: String, line: String): SubtitleQuery {
            seriesLine.find(line)?.let { match ->
                val (series, season, episode) = match.destructured
                return parse(series).copy(season = season.toInt(), episode = episode.toInt(), year = null)
            }
            val query = parse(title)
            return if (query.year == null && !query.isEpisode) query.copy(year = filmLine.find(line)?.groupValues?.get(1)?.toInt()) else query
        }
    }
}
