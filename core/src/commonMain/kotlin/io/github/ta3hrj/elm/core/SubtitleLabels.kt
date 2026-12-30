package io.github.ta3hrj.elm.core

/** Languages offered for the subtitle search. */
val SUBTITLE_LANGUAGES: List<String> = listOf(
    "tr", "en", "ar", "az-az", "bg", "bs", "cs", "da", "de", "el", "es", "et", "fa", "fi", "fr", "he", "hi", "hr", "hu", "id", "it", "ja", "ka",
    "kk", "ko", "ku", "lt", "lv", "mk", "nl", "no", "pl", "pt-br", "pt-pt", "ro", "ru", "sk", "sl", "sq", "sr", "sv", "th", "uk", "vi", "zh-cn", "zh-tw",
)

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
