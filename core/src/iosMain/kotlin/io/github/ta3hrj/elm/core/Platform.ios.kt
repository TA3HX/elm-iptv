package io.github.ta3hrj.elm.core

import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSCalendarUnitMonth
import platform.Foundation.NSCalendarUnitSecond
import platform.Foundation.NSCalendarUnitYear
import platform.Foundation.NSDate
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.localizedStringForLocaleIdentifier
import platform.Foundation.localizedStringForLanguageCode
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.timeZoneForSecondsFromGMT
import platform.Foundation.timeZoneWithName

actual fun dateParts(time: Long, timezone: String?): DateParts {
    val calendar = NSCalendar(calendarIdentifier = NSCalendarIdentifierGregorian)
    // An unknown name means UTC, as on Android and the desktop.
    calendar.timeZone = if (timezone == null) NSTimeZone.localTimeZone else NSTimeZone.timeZoneWithName(timezone) ?: NSTimeZone.timeZoneForSecondsFromGMT(0)
    val units = NSCalendarUnitYear or NSCalendarUnitMonth or NSCalendarUnitDay or NSCalendarUnitHour or NSCalendarUnitMinute or NSCalendarUnitSecond
    val c = calendar.components(units, fromDate = NSDate.dateWithTimeIntervalSince1970(time / 1000.0))
    return DateParts(c.year.toInt(), c.month.toInt(), c.day.toInt(), c.hour.toInt(), c.minute.toInt(), c.second.toInt())
}

internal actual fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

actual fun languageName(code: String, english: Boolean): String {
    val locale = NSLocale(localeIdentifier = if (english) "en" else "tr")
    // The country only says something where there are two of a language.
    val name = if (code.startsWith("pt-") || code.startsWith("zh-")) {
        locale.localizedStringForLocaleIdentifier(code.substringBefore('-') + "_" + code.substringAfter('-').uppercase())
    } else {
        locale.localizedStringForLanguageCode(code.substringBefore('-'))
    }
    return (name?.ifBlank { null } ?: code).replaceFirstChar { if (!english && it == 'i') 'İ' else it.uppercaseChar() }
}
