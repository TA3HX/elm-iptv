package io.github.ta3hrj.elm.core

/**
 * Search text without case and accents, so "cocuk" finds "ÇOCUK" and "istanbul" finds "İSTANBUL".
 * SQLite's LIKE only ignores case for English letters, so names are stored in this form as well.
 */
object SearchText {
    fun normalize(text: String): String {
        val folded = StringBuilder(text.length)
        for (ch in text) {
            folded.append(
                when (ch) {
                    // Turkish i's: whatever was typed, they all mean the same letter for searching.
                    'İ', 'I', 'ı' -> 'i'
                    else -> ch
                },
            )
        }
        val decomposed = decompose(folded.toString())
        val out = StringBuilder(decomposed.length)
        var space = false
        for (ch in decomposed) {
            if (ch.category == CharCategory.NON_SPACING_MARK) continue
            if (ch.isWhitespace()) {
                if (!space && out.isNotEmpty()) out.append(' ')
                space = true
                continue
            }
            space = false
            out.append(ch)
        }
        return out.toString().trimEnd().lowercase()
    }

    /** LIKE pattern characters typed by the user are matched literally. */
    fun escapeLike(text: String): String = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}

/** Letters split from their accents (Unicode NFD). */
internal expect fun decompose(text: String): String
