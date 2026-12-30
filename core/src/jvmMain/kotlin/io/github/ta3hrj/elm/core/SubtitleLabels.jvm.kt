package io.github.ta3hrj.elm.core

/** Languages offered for the search: the app's own first, then its other one, then the common ones by name. */
fun subtitleLanguages(appLanguage: String, locale: java.util.Locale): List<Pair<String, String>> {
    val collator = java.text.Collator.getInstance(locale)
    val (first, rest) = SUBTITLE_LANGUAGES.map { it to subtitleLanguageName(it, locale) }.partition { it.first == "tr" || it.first == "en" }
    return first.sortedByDescending { it.first == appLanguage } + rest.sortedWith { a, b -> collator.compare(a.second, b.second) }
}

fun subtitleLanguageName(code: String, locale: java.util.Locale): String {
    val tag = java.util.Locale.forLanguageTag(code)
    // The country only says something where there are two of a language.
    val name = if (code.startsWith("pt-") || code.startsWith("zh-")) tag.getDisplayName(locale) else tag.getDisplayLanguage(locale)
    return name.ifBlank { code }.replaceFirstChar { it.titlecase(locale) }
}

/** "+0,5 s": positive shows the lines later. */
fun subtitleOffsetLabel(ms: Long, locale: java.util.Locale): String =
    if (ms == 0L) "0" else "%+.2f".format(locale, ms / 1000.0).trimEnd('0').trimEnd(',', '.')
