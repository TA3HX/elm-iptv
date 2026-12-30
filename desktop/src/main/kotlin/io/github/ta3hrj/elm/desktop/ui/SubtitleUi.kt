package io.github.ta3hrj.elm.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import io.github.ta3hrj.elm.core.Lang
import io.github.ta3hrj.elm.core.OnlineSubtitle
import io.github.ta3hrj.elm.core.OnlineSubtitles
import io.github.ta3hrj.elm.core.SavedSubtitle
import io.github.ta3hrj.elm.core.SubtitleException
import io.github.ta3hrj.elm.core.SubtitleQuery
import io.github.ta3hrj.elm.core.label
import io.github.ta3hrj.elm.core.subtitleLanguageName
import io.github.ta3hrj.elm.core.subtitleLanguages
import io.github.ta3hrj.elm.core.subtitleOffsetLabel
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.desktop.player.FilmSubtitles
import io.github.ta3hrj.elm.desktop.player.VideoPlayer
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val Problem = Color(0xFFFFC857)
private val appLanguage get() = if (Lang.english) "en" else "tr"

/** The film's own subtitles, the downloaded one with its timing, and the search. */
@Composable
fun FilmSubtitleMenu(subtitles: FilmSubtitles, player: VideoPlayer, onSearch: () -> Unit) {
    val current = subtitles.current
    val on = current?.enabled == true
    fun check(selected: Boolean) = if (selected) "✓ " else "   "
    PlayerMenuButton(Icons.Filled.Subtitles, tx("Altyazı", "Subtitles")) { close ->
        val own = runCatching { subtitles.ownTracks() }.getOrElse { emptyList() }.filter { it.id >= 0 }
        val selected = runCatching { player.subtitleTrack() }.getOrElse { -1 }
        DropdownMenuItem(text = { Text(check(!on && own.none { it.id == selected }) + tx("Kapalı", "Off")) }, onClick = { subtitles.chooseOwn(-1); close() })
        for (t in own) {
            DropdownMenuItem(text = { Text(check(!on && t.id == selected) + t.name) }, onClick = { subtitles.chooseOwn(t.id); close() })
        }
        if (current != null) {
            DropdownMenuItem(
                text = { Text(check(on) + "${subtitleLanguageName(current.language, Lang.locale)} · ${current.label.take(50)}") },
                onClick = { subtitles.turnOn(); close() },
            )
            if (on) {
                HorizontalDivider()
                val offset = subtitleOffsetLabel(current.offsetMs, Lang.locale)
                Text(
                    tx("Altyazı zamanlaması: $offset sn", "Subtitle timing: $offset s"),
                    style = MaterialTheme.typography.labelMedium, color = Muted, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
                Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((label, ms) in listOf("−1" to -1_000L, "−¼" to -250L, "+¼" to 250L, "+1" to 1_000L)) {
                        OutlinedButton(onClick = { subtitles.shift(ms) }) { Text(label) }
                    }
                    OutlinedButton(onClick = { subtitles.setOffset(0) }) { Text("0") }
                }
            }
        }
        HorizontalDivider()
        DropdownMenuItem(text = { Text(tx("   İnternetten altyazı bul…", "   Find subtitles online…")) }, onClick = { close(); onSearch() })
    }
}

/** Search on OpenSubtitles.com in a window of its own, so it shows above the video. */
@Composable
fun SubtitleSearchWindow(
    service: OnlineSubtitles,
    subtitles: FilmSubtitles,
    player: VideoPlayer,
    initial: SubtitleQuery,
    /** The film's database id, when the provider tells it. */
    databaseId: suspend () -> Int?,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial.name) }
    var language by remember { mutableStateOf(appLanguage) }
    var found by remember { mutableStateOf<List<OnlineSubtitle>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf(false) }
    var askLogin by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var known by remember { mutableStateOf<SubtitleQuery?>(null) }

    fun say(text: String?, isProblem: Boolean = false) {
        status = text
        problem = isProblem
    }

    fun search() {
        val typed = name.trim().ifEmpty { return }
        job?.cancel()
        job = scope.launch {
            found = emptyList()
            say(tx("Aranıyor…", "Searching…"))
            try {
                val query = if (typed == initial.name) {
                    known ?: initial.copy(tmdbId = databaseId()).also { known = it }
                } else {
                    // The year and the id belong to the film's own name.
                    initial.copy(name = typed, year = null, tmdbId = null)
                }
                found = service.search(query, language, player.frameRate())
                say(if (found.isEmpty()) tx("Bu dilde altyazı bulunamadı. Başka dil seçin ya da adı düzeltin.", "No subtitles in this language. Choose another one or change the name.") else null)
            } catch (e: SubtitleException) {
                say(e.message, true)
            }
        }
    }

    fun download(subtitle: OnlineSubtitle) {
        job?.cancel()
        job = scope.launch {
            say(tx("İndiriliyor…", "Downloading…"))
            try {
                val file = service.download(subtitle.fileId)
                if (subtitles.use(SavedSubtitle(language, subtitle.release.take(90), file.text))) {
                    val left = file.remaining?.let { tx(" Bugün kalan indirme: $it.", " Downloads left today: $it.") }.orEmpty()
                    say(tx("Altyazı yüklendi.", "Subtitles loaded.") + left)
                } else {
                    say(tx("Bu altyazı dosyası okunamadı, başka birini seçin.", "This subtitle file could not be read, choose another."), true)
                }
            } catch (e: SubtitleException) {
                say(e.message, true)
                askLogin = e.reason == SubtitleException.Reason.QUOTA || e.reason == SubtitleException.Reason.LOGIN
            }
        }
    }

    LaunchedEffect(Unit) { search() }
    DialogWindow(
        onCloseRequest = onClose,
        state = rememberDialogState(size = DpSize(640.dp, 600.dp)),
        title = tx("İnternetten altyazı", "Online subtitles"),
        alwaysOnTop = true,
    ) {
        ElmTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(name, { name = it.take(100) }, label = { Text(tx("Film veya dizi adı", "Film or series name")) }, singleLine = true, modifier = Modifier.weight(1f))
                        LanguageButton(language) { language = it; search() }
                        Button(onClick = ::search) { Text(tx("Ara", "Search")) }
                    }
                    val detail = if (initial.isEpisode) "S${initial.season} E${initial.episode} · " else ""
                    Text(detail + "OpenSubtitles.com", style = MaterialTheme.typography.bodySmall, color = Muted)
                    status?.let { Text(it, color = if (problem) Problem else Color.Unspecified) }
                    if (askLogin) SubtitleLogin(service) { askLogin = false; say(tx("Giriş yapıldı. Altyazıyı yeniden seçin.", "Signed in. Choose the subtitles again.")) }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(found.take(25), key = { it.fileId }) { subtitle ->
                            Column(Modifier.fillMaxWidth().clickable { download(subtitle) }.padding(vertical = 8.dp, horizontal = 4.dp)) {
                                val lines = subtitle.label().split('\n', limit = 2)
                                Text(lines[0])
                                lines.getOrNull(1)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Muted) }
                            }
                            HorizontalDivider()
                        }
                    }
                    OutlinedButton(onClick = onClose, modifier = Modifier.align(Alignment.End)) { Text(tx("Kapat", "Close")) }
                }
            }
        }
    }
}

/** The chosen language; with [none] the list starts with an entry for "no language" (""). */
@Composable
fun LanguageButton(code: String, none: String? = null, onChoose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(if (code.isEmpty()) none.orEmpty() else subtitleLanguageName(code, Lang.locale)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 420.dp)) {
            if (none != null) DropdownMenuItem(text = { Text(none) }, onClick = { open = false; onChoose("") })
            for ((c, label) in subtitleLanguages(appLanguage, Lang.locale)) {
                DropdownMenuItem(text = { Text(if (c == code) "✓ $label" else label) }, onClick = { open = false; onChoose(c) })
            }
        }
    }
}

/** The user's own free OpenSubtitles account, for more downloads a day. */
@Composable
fun SubtitleLogin(service: OnlineSubtitles, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            tx(
                "Kendi ücretsiz OpenSubtitles hesabınızla günlük indirme hakkınız artar. Bilgiler bu bilgisayarda kalır, yalnızca OpenSubtitles'a gönderilir.",
                "Your own free OpenSubtitles account raises the daily limit. The login stays on this computer and is only sent to OpenSubtitles.",
            ),
            style = MaterialTheme.typography.bodySmall, color = Muted,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(name, { name = it }, label = { Text(tx("Kullanıcı adı", "User name")) }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(password, { password = it }, label = { Text(tx("Parola", "Password")) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
            Button(
                enabled = !busy && name.isNotBlank() && password.isNotEmpty(),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            service.signIn(name.trim(), password)
                            onDone()
                        } catch (e: SubtitleException) {
                            error = e.message
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(tx("Giriş yap", "Sign in")) }
        }
        error?.let { Text(it, color = Problem) }
    }
}

/** Settings: who is signed in to OpenSubtitles, or the login. */
@Composable
fun SubtitleAccount(service: OnlineSubtitles) {
    val user by service.user.collectAsState()
    var open by remember { mutableStateOf(false) }
    if (user != null) {
        Text(user.orEmpty(), color = Muted)
        OutlinedButton(onClick = { service.signOut() }) { Text(tx("Çıkış yap", "Sign out")) }
    } else if (open) {
        SubtitleLogin(service) { open = false }
    } else {
        OutlinedButton(onClick = { open = true }) { Text(tx("Giriş yap", "Sign in")) }
    }
}
