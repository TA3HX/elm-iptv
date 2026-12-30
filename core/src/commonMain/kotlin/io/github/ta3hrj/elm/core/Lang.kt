package io.github.ta3hrj.elm.core

/**
 * The app's two languages. Texts are written next to their use as `tx("Türkçe", "English")`,
 * so both languages stay together and nothing can be left untranslated by accident.
 */
expect object Lang {
    enum class Choice { SYSTEM, TURKISH, ENGLISH }

    var english: Boolean
        private set

    /** Applies a language choice; SYSTEM follows the device (Turkish if the device is Turkish, else English). */
    fun apply(choice: Choice)
}

/** Returns [tr] or [en] depending on the selected language. */
fun tx(tr: String, en: String): String = if (Lang.english) en else tr
