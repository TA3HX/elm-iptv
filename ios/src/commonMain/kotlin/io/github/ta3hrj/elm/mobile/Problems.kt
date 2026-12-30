package io.github.ta3hrj.elm.mobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ta3hrj.elm.core.Redact
import io.github.ta3hrj.elm.core.dateParts

/** The last problems, without logins, for the user to look at or send on. Nothing is sent by itself. */
class Problems(private val files: Files, private val now: () -> Long) {
    var lines by mutableStateOf(files.read(FILE)?.lines()?.filter { it.isNotBlank() }.orEmpty())
        private set

    fun add(text: String) {
        val t = dateParts(now())
        fun two(n: Int) = AppModel.two(n)
        val line = "${t.year}-${two(t.month)}-${two(t.day)} ${two(t.hour)}:${two(t.minute)} " + Redact.text(text).replace('\n', ' ').take(400)
        lines = (listOf(line) + lines).take(KEEP)
        runCatching { files.write(FILE, lines.joinToString("\n")) }
    }

    fun clear() {
        lines = emptyList()
        files.delete(FILE)
    }

    private companion object {
        const val FILE = "problems.txt"
        const val KEEP = 100
    }
}
