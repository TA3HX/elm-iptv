package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.OnlineSubtitle
import io.github.ta3hrj.elm.core.SUBTITLE_LANGUAGES
import io.github.ta3hrj.elm.core.SavedSubtitle
import io.github.ta3hrj.elm.core.SubtitleException
import io.github.ta3hrj.elm.core.label
import io.github.ta3hrj.elm.core.languageName
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.FilmSubtitles
import io.github.ta3hrj.elm.mobile.VideoEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val english: Boolean get() = tx("tr", "en") == "en"

/** The film's own subtitles, the downloaded one, and looking for others on OpenSubtitles.com. */
@Composable
fun SubtitlePanel(model: AppModel, subtitles: FilmSubtitles, modifier: Modifier = Modifier) {
    var language by remember { mutableStateOf(model.data.settings.subtitleLanguage.ifEmpty { tx("tr", "en") }) }
    var choosing by remember { mutableStateOf(false) }
    var results by remember(subtitles) { mutableStateOf<List<OnlineSubtitle>?>(null) }
    var note by remember(subtitles) { mutableStateOf<String?>(null) }
    var working by remember(subtitles) { mutableStateOf(false) }
    // VLC tells the tracks a little after the film starts.
    val tracks by produceState(emptyList(), subtitles) {
        while (true) {
            value = model.engine.subtitleTracks()
            delay(1_000)
        }
    }
    val scope = rememberCoroutineScope()

    fun CoroutineScope.work(block: suspend () -> Unit) = launch {
        working = true
        note = null
        try {
            block()
        } catch (e: SubtitleException) {
            note = e.message
        } finally {
            working = false
        }
    }

    Column(modifier.verticalScroll(rememberScrollState())) {
        Section(tx("Altyazı", "Subtitles"))
        val own = subtitles.current
        val downloaded = own?.enabled == true
        Choice(tx("Kapalı", "Off"), !downloaded && tracks.none { it.id >= 0 && it.selected }) { subtitles.choose(VideoEngine.NO_SUBTITLE) }
        for (t in tracks) if (t.id >= 0) Choice(t.name, !downloaded && t.selected) { subtitles.choose(t.id) }
        if (own != null) {
            Choice(tx("İndirilen: ", "Downloaded: ") + own.label.substringBefore('\n'), downloaded) { subtitles.turnOn() }
            if (downloaded) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { subtitles.shift(-500) }) { Text(tx("Erken", "Earlier")) }
                    Text(seconds(own.offsetMs), color = Muted)
                    TextButton(onClick = { subtitles.shift(+500) }) { Text(tx("Geç", "Later")) }
                }
            }
        }
        if (!model.subtitleService.available) return@Column
        Section(tx("İnternette ara", "Search online"))
        Text("OpenSubtitles.com · ${subtitles.query.label}", color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { choosing = true }) { Text(languageName(language, english), maxLines = 1) }
            TextButton(enabled = !working, onClick = { scope.work { results = model.subtitleService.search(subtitles.query, language, 0f) } }) { Text(tx("Ara", "Search")) }
            if (working) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        note?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        if (results?.isEmpty() == true) Text(tx("Altyazı bulunamadı.", "No subtitles found."), color = Muted, modifier = Modifier.padding(horizontal = 16.dp))
        for (r in results.orEmpty()) {
            Text(
                r.label(),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().clickable(enabled = !working) {
                    scope.work {
                        val download = model.subtitleService.download(r.fileId)
                        note = when {
                            !subtitles.use(SavedSubtitle(r.language, r.label(), download.text)) -> tx("Bu altyazı okunamadı.", "This subtitle could not be read.")
                            download.remaining != null -> tx("Yüklendi. Bugün kalan indirme: ${download.remaining}.", "Loaded. Downloads left today: ${download.remaining}.")
                            else -> tx("Yüklendi.", "Loaded.")
                        }
                    }
                }.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
    if (choosing) {
        LanguageDialog(language, none = null, onDismiss = { choosing = false }) {
            language = it
            results = null
            choosing = false
        }
    }
}

/** "+1.5 s" */
private fun seconds(ms: Long): String = (if (ms > 0) "+" else if (ms < 0) "−" else "") + "${kotlin.math.abs(ms) / 1000}.${kotlin.math.abs(ms) % 1000 / 100}" + tx(" sn", " s")

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** [none] is the text of a first choice for "no language" (an empty code). */
@Composable
fun LanguageDialog(selected: String, none: String?, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tx("Altyazı dili", "Subtitle language")) },
        text = {
            Box(Modifier.heightIn(max = 420.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (none != null) Choice(none, selected.isEmpty()) { onSelect("") }
                    // The app's own two languages first, the rest by name.
                    val codes = SUBTITLE_LANGUAGES.take(2) + SUBTITLE_LANGUAGES.drop(2).sortedBy { languageName(it, english) }
                    for (code in codes) Choice(languageName(code, english), code == selected) { onSelect(code) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tx("Kapat", "Close")) } },
    )
}
