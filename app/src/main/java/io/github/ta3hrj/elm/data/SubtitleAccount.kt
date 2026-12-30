package io.github.ta3hrj.elm.data

import android.content.SharedPreferences
import io.github.ta3hrj.elm.core.SubtitleAccountStore

/** The OpenSubtitles login in the app's private settings; not part of backups. */
class SubtitleAccount(private val prefs: SharedPreferences) : SubtitleAccountStore {
    override fun get(key: String): String? = prefs.getString(key, null)

    override fun put(values: Map<String, String?>) {
        prefs.edit().apply { values.forEach { (key, value) -> if (value == null) remove(key) else putString(key, value) } }.apply()
    }
}
