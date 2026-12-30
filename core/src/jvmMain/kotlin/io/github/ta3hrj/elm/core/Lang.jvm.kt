package io.github.ta3hrj.elm.core

import java.util.Locale

actual object Lang {
    actual enum class Choice { SYSTEM, TURKISH, ENGLISH }

    @Volatile
    actual var english: Boolean = Locale.getDefault().language != "tr"
        private set

    actual fun apply(choice: Choice) = apply(choice, Locale.getDefault().language)

    fun apply(choice: Choice, deviceLanguage: String) {
        english = when (choice) {
            Choice.TURKISH -> false
            Choice.ENGLISH -> true
            Choice.SYSTEM -> deviceLanguage != "tr"
        }
    }

    /** Locale for dates and number formatting in the selected language. */
    val locale: Locale get() = if (english) Locale.ENGLISH else Locale.forLanguageTag("tr")
}
