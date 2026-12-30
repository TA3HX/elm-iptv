package io.github.ta3hrj.elm.core

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

actual fun dateParts(time: Long, timezone: String?): DateParts {
    val c = Calendar.getInstance(timezone?.let { TimeZone.getTimeZone(it) } ?: TimeZone.getDefault(), Locale.ROOT)
    c.timeInMillis = time
    return DateParts(
        c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
        c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND),
    )
}

internal actual fun currentTimeMillis(): Long = System.currentTimeMillis()

actual fun languageName(code: String, english: Boolean): String =
    subtitleLanguageName(code, if (english) Locale.ENGLISH else Locale.forLanguageTag("tr"))
