package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.ConnectionTest
import io.github.ta3hrj.elm.core.PlaylistException
import io.github.ta3hrj.elm.core.Redact
import io.github.ta3hrj.elm.core.XtreamAccount
import io.github.ta3hrj.elm.core.dateParts
import io.github.ta3hrj.elm.core.label
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.account
import io.github.ta3hrj.elm.mobile.AppModel.Companion.two
import io.github.ta3hrj.elm.mobile.SavedPlaylist
import io.github.ta3hrj.elm.mobile.Scopes
import io.github.ta3hrj.elm.mobile.removeReminder
import io.github.ta3hrj.elm.mobile.setGroup
import io.github.ta3hrj.elm.mobile.showChannel
import io.github.ta3hrj.elm.mobile.testConnection
import kotlinx.coroutines.launch

/** What was hidden, to show it again. */
@Composable
fun HiddenPage(model: AppModel, onBack: () -> Unit) {
    val id = model.playlist?.id ?: 0
    val groups = model.data.flagsOf(id).filter { it.hidden }
    val channels = model.data.hiddenChannels[id].orEmpty()
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tx("Gizlenenler", "Hidden"), onBack)
        if (groups.isEmpty() && channels.isEmpty()) return@Column EmptyNote(tx("Gizlenen bir şey yok. Gizlemek için kanala ya da kategoriye uzun dokunun.", "Nothing is hidden. Touch and hold a channel or category to hide it."))
        LazyColumn(Modifier.fillMaxSize()) {
            items(groups) { g ->
                val kind = when (g.scope) { Scopes.MOVIE -> tx("Film kategorisi", "Film category"); Scopes.SERIES -> tx("Dizi kategorisi", "Series category"); else -> tx("Kanal kategorisi", "Channel category") }
                HiddenRow(g.name, kind) { model.setGroup(g.scope, g.name, hidden = false) }
            }
            items(channels.entries.toList(), key = { it.key }) { (url, name) -> HiddenRow(name, tx("Kanal", "Channel")) { model.showChannel(url) } }
        }
    }
}

@Composable
private fun HiddenRow(name: String, kind: String, onShow: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(kind, color = Muted, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onShow) { Text(tx("Göster", "Show")) }
    }
}

@Composable
fun RemindersPage(model: AppModel, onBack: () -> Unit) {
    val now = rememberNow(model)
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tx("Hatırlatmalar", "Reminders"), onBack)
        if (model.data.reminders.isEmpty()) return@Column EmptyNote(tx("Hatırlatma yok. Yayın akışında gelecek bir programa dokunun.", "No reminders. Tap a coming programme in the TV guide."))
        LazyColumn(Modifier.fillMaxSize()) {
            items(model.data.reminders, key = { it.id }) { r ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${day(r.start, now)} ${clock(r.start)} · ${r.channelName}", maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { model.removeReminder(r) }) { Icon(Icons.Filled.Delete, contentDescription = tx("Sil", "Delete")) }
                }
            }
        }
    }
}

/** Playing, refreshing and what the app does by itself. */
@Composable
fun PlaybackPage(model: AppModel, onBack: () -> Unit) {
    val s = model.data.settings
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tx("Oynatma", "Playback"), onBack)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            ChoiceRow(tx("Tampon", "Buffer"), listOf(0 to tx("Küçük (hızlı geçiş)", "Small (quick changes)"), 1 to tx("Normal", "Normal"), 2 to tx("Büyük (zayıf bağlantı)", "Large (weak connection)")), s.bufferSize) { v -> model.setSettings { it.copy(bufferSize = v) } }
            ChoiceRow(tx("Ses gecikmesi", "Sound delay"), DELAYS.map { it to delayLabel(it) }, s.audioDelayMs) { model.setAudioDelay(it) }
            SwitchRow(tx("Açılışta son kanalı aç", "Open the last channel on start"), s.resumeLastChannel) { on -> model.setSettings { it.copy(resumeLastChannel = on) } }
            ChoiceRow(tx("\"Hâlâ izliyor musunuz?\"", "\"Still watching?\""), listOf(0, 2, 3, 4, 6).map { it to if (it == 0) tx("Sorma", "Never ask") else tx("$it saat sonra", "After $it hours") }, s.idleHours) { v -> model.setSettings { it.copy(idleHours = v) } }
            ChoiceRow(tx("Listeyi kendiliğinden yenile", "Refresh the playlist by itself"), listOf(0, 6, 12, 24).map { it to if (it == 0) tx("Kapalı", "Off") else tx("$it saatte bir", "Every $it hours") }, s.autoRefreshHours) { v -> model.setSettings { it.copy(autoRefreshHours = v) } }
            Note(tx("Liste, uygulama açılırken ya da öne gelirken eskidiyse yenilenir.", "An old playlist is refreshed when the app is opened or comes to the front."))
        }
    }
}

private val DELAYS = (-AppModel.AUDIO_DELAY_MAX_MS..AppModel.AUDIO_DELAY_MAX_MS step 100).toList()

fun delayLabel(ms: Int): String = when {
    ms == 0 -> tx("Yok", "None")
    ms > 0 -> tx("Ses $ms ms geç", "Sound $ms ms later")
    else -> tx("Ses ${-ms} ms erken", "Sound ${-ms} ms earlier")
}

/** How quickly the provider answers and a channel downloads. */
@Composable
fun ConnectionPage(model: AppModel, onBack: () -> Unit) {
    var result by remember { mutableStateOf<ConnectionTest.Result?>(null) }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tx("Bağlantı testi", "Connection test"), onBack)
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(tx("Sağlayıcının yanıt süresini ve ilk kanalın indirme hızını yaklaşık 10 saniyede ölçer. En çok 40 MB veri kullanır.", "Measures the provider's answer time and the first channel's download speed in about 10 seconds. Uses up to 40 MB of data."), color = Muted)
            Button(enabled = !working, onClick = {
                working = true
                result = null
                scope.launch {
                    result = model.testConnection()
                    working = false
                }
            }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(50.dp)) { if (working) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text(tx("Testi başlat", "Start the test")) }
            result?.let { r ->
                Text(tx("Yanıt süresi: ", "Answer time: ") + (r.answerMs?.let { "$it ms" } ?: tx("ulaşılamadı", "not reached")))
                r.mbps?.let {
                    Text(tx("Hız: ", "Speed: ") + "${(it * 10).toInt() / 10.0} Mbit/s", modifier = Modifier.padding(top = 6.dp))
                    Text(ConnectionTest.advice(it), color = Accent, modifier = Modifier.padding(top = 6.dp))
                }
                r.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp)) }
            }
        }
    }
}

@Composable
fun ProblemsPage(model: AppModel, onBack: () -> Unit) {
    val lines = model.problems.lines
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tx("Hata günlüğü", "Error log"), onBack)
        if (lines.isEmpty()) return@Column EmptyNote(tx("Kayıtlı hata yok.", "No errors were kept."))
        Note(tx("Adreslerdeki giriş bilgileri çıkarılır. Günlük yalnızca siz paylaşırsanız telefondan çıkar.", "Logins are removed from addresses. The log only leaves the phone when you share it."))
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { model.device.shareText("elm-iptv-log.txt", lines.joinToString("\n")) }) { Text(tx("Paylaş", "Share")) }
            TextButton(onClick = { model.problems.clear() }) { Text(tx("Temizle", "Clear")) }
        }
        LazyColumn(Modifier.fillMaxSize()) { items(lines) { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) } }
    }
}

/** What the provider says about the subscription. */
@Composable
fun AccountDialog(model: AppModel, p: SavedPlaylist, onClose: () -> Unit) {
    var account by remember { mutableStateOf<XtreamAccount?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(p.id) {
        try {
            account = model.account(p)
        } catch (e: PlaylistException) {
            problem = Redact.text(e.message.orEmpty())
        }
    }
    fun date(seconds: Long) = dateParts(seconds * 1000).let { "${AppModel.two(it.day)}.${AppModel.two(it.month)}.${it.year}" }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tx("Hesap: ", "Account: ") + p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                val a = account
                if (a == null && problem == null) CircularProgressIndicator()
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (a != null) {
                    a.status?.let { Text(tx("Durum: ", "Status: ") + it) }
                    Text(tx("Bitiş: ", "Ends: ") + (a.expiresAt?.let(::date) ?: tx("belirtilmemiş", "not given")))
                    if (a.maxConnections != null) Text(tx("Bağlantı: ", "Connections: ") + "${a.activeConnections ?: 0} / ${a.maxConnections}")
                    a.createdAt?.let { Text(tx("Açılış: ", "Since: ") + date(it)) }
                    a.message?.takeIf { it.isNotBlank() }?.let { Text(it, color = Muted, modifier = Modifier.padding(top = 6.dp)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tx("Kapat", "Close")) } },
    )
}

@Composable
fun Note(text: String) = Text(text, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

@Composable
fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(on, onChange)
    }
}

@Composable
fun LinkRow(label: String, value: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        value?.let { Text(it, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 190.dp)) }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Muted)
    }
}

/** A setting with several values. */
@Composable
fun <T> ChoiceRow(label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    LinkRow(label, options.firstOrNull { it.first == selected }?.second) { open = true }
    if (open) ChoiceDialog(label, options, selected, { open = false }, onSelect)
}

@Composable
fun AddRow(label: String, onClick: () -> Unit) = TextButton(onClick = onClick, modifier = Modifier.padding(horizontal = 8.dp)) {
    Icon(Icons.Filled.Add, contentDescription = null)
    Spacer(Modifier.width(8.dp))
    Text(label)
}
