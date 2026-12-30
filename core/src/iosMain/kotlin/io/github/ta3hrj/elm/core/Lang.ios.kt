package io.github.ta3hrj.elm.core

import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages
import kotlin.concurrent.Volatile

actual object Lang {
    actual enum class Choice { SYSTEM, TURKISH, ENGLISH }

    @Volatile
    actual var english: Boolean = !deviceIsTurkish()
        private set

    actual fun apply(choice: Choice) {
        english = when (choice) {
            Choice.TURKISH -> false
            Choice.ENGLISH -> true
            Choice.SYSTEM -> !deviceIsTurkish()
        }
    }

    private fun deviceIsTurkish(): Boolean =
        (NSLocale.preferredLanguages.firstOrNull() as? String)?.substringBefore('-') == "tr"
}
