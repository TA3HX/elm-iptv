package io.github.ta3hrj.elm.core

/** Languages offered for the search: the app's own first, then its other one, then the common ones by name. */
fun subtitleLanguages(appLanguage: String, locale: java.util.Locale): List<Pair<String, String>> {
    val all = listOf(
        "tr", "en", "ar", "az-az", "bg", "bs", "cs", "da", "de", "el", "es", "et", "fa", "fi", "fr", "he", "hi", "hr", "hu", "id", "it", "ja", "ka",
        "kk", "ko", "ku", "lt", "lv", "mk", "nl", "no", "pl", "pt-br", "pt-pt", "ro", "ru", "sk", "sl", "sq", "sr", "sv", "th", "uk", "vi", "zh-cn", "zh-tw",
    )
    val collator = java.text.Collator.getInstance(locale)
    val (first, rest) = all.map { it to subtitleLanguageName(it, locale) }.partition { it.first == "tr" || it.first == "en" }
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

/** Two lines for a result list: the release, then the film and what to know about the file. */
fun OnlineSubtitle.label(): String = listOfNotNull(
    release.take(90),
    listOfNotNull(
        feature.take(60).ifEmpty { null },
        tx("$downloads indirme", "$downloads downloads"),
        tx("işitme engelliler", "hearing impaired").takeIf { hearingImpaired },
        tx("makine çevirisi", "machine translated").takeIf { machineTranslated },
        tx("yalnızca yabancı konuşmalar", "foreign speech only").takeIf { foreignPartsOnly },
    ).joinToString(" · "),
).joinToString("\n")
