package io.github.ta3hrj.elm.core

/** The calendar fields of a moment. */
data class DateParts(val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int, val second: Int)

/** [time] (epoch milliseconds) in [timezone], such as "Europe/Istanbul"; null is the device's own time zone. */
expect fun dateParts(time: Long, timezone: String? = null): DateParts

internal expect fun currentTimeMillis(): Long

/** The language's name in Turkish or English, for a code such as "de" or "pt-br". */
expect fun languageName(code: String, english: Boolean): String

internal fun Int.pad(length: Int = 2): String = toString().padStart(length, '0')
internal fun Long.pad(length: Int = 2): String = toString().padStart(length, '0')
