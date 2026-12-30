package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.Camera
import io.github.ta3hrj.elm.core.Cameras
import io.github.ta3hrj.elm.core.SubtitleException
import io.github.ta3hrj.elm.core.label
import io.github.ta3hrj.elm.core.languageName
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.APP_VERSION
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.BackupPasswordNeeded
import io.github.ta3hrj.elm.mobile.ListOrder
import io.github.ta3hrj.elm.mobile.SavedPlaylist
import io.github.ta3hrj.elm.mobile.askPin
import io.github.ta3hrj.elm.mobile.checkVersion
import io.github.ta3hrj.elm.mobile.clearHistory
import io.github.ta3hrj.elm.mobile.setHideAdult
import io.github.ta3hrj.elm.mobile.setLists
import io.github.ta3hrj.elm.mobile.settingsNeedPin
import kotlinx.coroutines.launch
import kotlinx.serialization.json.add

private enum class Page { MAIN, ADD, EDIT, CAMERAS, RECORDINGS, PROFILES, REMINDERS, HIDDEN, PLAYBACK, CONNECTION, PROBLEMS }

@Composable
fun SettingsScreen(model: AppModel) {
    var page by rememberSaveable { mutableStateOf(Page.MAIN) }
    if (model.settingsNeedPin) return LockedSettings(model)
    val back = { page = Page.MAIN }
    when (page) {
        Page.MAIN -> MainPage(model) { page = it }
        Page.ADD -> Column(Modifier.fillMaxSize().imePadding()) {
            ScreenTitle(tx("Liste ekle", "Add a playlist"), back)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) { AddPlaylistForm(model, onAdded = back) }
        }
        Page.EDIT -> Column(Modifier.fillMaxSize().imePadding()) {
            ScreenTitle(tx("Listeyi düzenle", "Edit the playlist"), back)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) { model.playlist?.let { AddPlaylistForm(model, it, back) } }
        }
        Page.PROFILES -> ProfilesPage(model, back)
        Page.REMINDERS -> RemindersPage(model, back)
        Page.HIDDEN -> HiddenPage(model, back)
        Page.PLAYBACK -> PlaybackPage(model, back)
        Page.CONNECTION -> ConnectionPage(model, back)
        Page.PROBLEMS -> ProblemsPage(model, back)
        Page.CAMERAS -> CamerasScreen(model, back)
        Page.RECORDINGS -> RecordingsPage(model, back)
    }
}

/** A kids profile, or settings that ask for the PIN. Changing the profile still works from here. */
@Composable
private fun LockedSettings(model: AppModel) = Column(Modifier.fillMaxSize()) {
    ScreenTitle(tx("Ayarlar", "Settings")) { ProfileButton(model) }
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(tx("Ayarlar kilitli.", "Settings are locked."), color = Muted)
        TextButton(onClick = { model.askPin {} }) { Text(tx("PIN ile aç", "Unlock with the PIN")) }
    }
}

@Composable
private fun MainPage(model: AppModel, open: (Page) -> Unit) {
    val s = model.data.settings
    var clearing by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(tx("Ayarlar", "Settings")) { ProfileButton(model) }
        Playlists(model) { open(Page.EDIT) }
        AddRow(tx("Liste ekle", "Add a playlist")) { open(Page.ADD) }
        LinkRow(tx("IP kameralar", "IP cameras"), model.cameras().size.takeIf { it > 0 }?.toString()) { open(Page.CAMERAS) }
        if (AppModel.RECORDING) LinkRow(tx("Kayıtlar", "Recordings"), null) { open(Page.RECORDINGS) }
        LinkRow(tx("Hatırlatmalar", "Reminders"), model.data.reminders.size.takeIf { it > 0 }?.toString()) { open(Page.REMINDERS) }

        Section(tx("Profiller ve kilit", "Profiles and lock"))
        LinkRow(tx("Profiller ve PIN", "Profiles and PIN"), model.profile.displayName) { open(Page.PROFILES) }
        SwitchRow(tx("Yetişkin kategorilerini gizle", "Hide adult categories"), s.hideAdult) { on -> model.askPin { model.setHideAdult(on) } }
        LinkRow(tx("Gizlenenler", "Hidden"), null) { open(Page.HIDDEN) }

        Section(tx("Sıralama", "Order"))
        ChoiceRow(tx("Kanallar", "Channels"), listOf(ListOrder.PLAYLIST to tx("Listedeki sıra", "Playlist order"), ListOrder.NUMBER to tx("Numaraya göre", "By number"), ListOrder.NAME to tx("Ada göre", "By name")), s.channelOrder) { v -> model.setLists { it.copy(channelOrder = v) } }
        ChoiceRow(tx("Kategoriler", "Categories"), listOf(ListOrder.PLAYLIST to tx("Listedeki sıra", "Playlist order"), ListOrder.NAME to tx("Ada göre", "By name")), s.groupOrder) { v -> model.setLists { it.copy(groupOrder = v) } }
        LinkRow(tx("Filmler ve diziler", "Films and series"), s.vodOrder.label()) { sorting = true }

        Section(tx("Oynatma", "Playback"))
        LinkRow(tx("Tampon, ses, açılış ve yenileme", "Buffer, sound, start and refresh"), null) { open(Page.PLAYBACK) }
        LinkRow(tx("Bağlantı testi", "Connection test"), null) { open(Page.CONNECTION) }
        LinkRow(tx("Hata günlüğü", "Error log"), model.problems.lines.size.takeIf { it > 0 }?.toString()) { open(Page.PROBLEMS) }
        LinkRow(tx("İzleme geçmişini sil", "Clear the watch history"), null) { clearing = true }

        SubtitleSettings(model)

        Section(tx("Yedek", "Backup"))
        Note(
            tx(
                "Listeler, girişler, profiller, PIN, favoriler, kendi listeleriniz ve ayarlar. Aynı dosya televizyon ve bilgisayar sürümlerinde de açılır.",
                "Playlists, logins, profiles, PIN, favorites, your own lists and settings. The same file works on the TV and computer versions.",
            ),
        )
        Row(Modifier.padding(horizontal = 8.dp)) {
            SaveButton(model)
            RestoreButton(model)
        }

        Section(tx("Dil", "Language"))
        Row(Modifier.padding(horizontal = 16.dp)) {
            for ((code, label) in listOf("system" to tx("Telefonun dili", "Phone's language"), "tr" to "Türkçe", "en" to "English")) {
                FilterChip(s.language == code, { model.setLanguage(code) }, label = { Text(label) }, modifier = Modifier.padding(end = 8.dp))
            }
        }
        About(model)
    }
    if (sorting) VodOrderDialog(model) { sorting = false }
    if (clearing) {
        ConfirmDelete(tx("İzleme geçmişi", "the watch history"), tx("Bu profilin son izlenenleri ve filmlerde kaldığı yerler silinir.", "This profile's recently watched channels and film positions are deleted."), { clearing = false }) { model.clearHistory() }
    }
}

@Composable
private fun Playlists(model: AppModel, onEdit: () -> Unit) {
    var removing by remember { mutableStateOf<SavedPlaylist?>(null) }
    var guideOf by remember { mutableStateOf<SavedPlaylist?>(null) }
    var menuOf by remember { mutableStateOf<SavedPlaylist?>(null) }
    var accountOf by remember { mutableStateOf<SavedPlaylist?>(null) }
    Section(tx("Listeler", "Playlists"))
    for (p in model.data.playlists) {
        val active = p.id == model.playlist?.id
        Row(
            Modifier.fillMaxWidth().clickable { model.selectPlaylist(p.id) }.heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = active, onClick = { model.selectPlaylist(p.id) })
            Column(Modifier.weight(1f)) {
                Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val kind = when { p.isXtream -> "Xtream Codes"; p.isCameras -> tx("IP kamera", "IP camera"); else -> "M3U" }
                Text(kind, color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            if (active && !p.isCameras) {
                IconButton(onClick = { menuOf = p }) { Icon(Icons.Filled.MoreVert, contentDescription = tx("Liste ayarları", "Playlist settings")) }
                IconButton(onClick = { model.refresh() }, enabled = model.busy == null) { Icon(Icons.Filled.Refresh, contentDescription = tx("Yenile", "Refresh")) }
            }
            IconButton(onClick = { removing = p }) { Icon(Icons.Filled.Delete, contentDescription = tx("Sil", "Delete")) }
        }
    }
    removing?.let { p ->
        ConfirmDelete(p.name, tx("Listenin girişi ve favorileri bu telefondan silinir.", "Its login and favorites are deleted from this phone."), { removing = null }) { model.removePlaylist(p.id) }
    }
    menuOf?.let { p ->
        MenuDialog(p.name, buildList {
            add(Entry(tx("Düzenle", "Edit")) { onEdit() })
            add(Entry(tx("Yayın akışı ayarı", "Guide settings")) { guideOf = p })
            if (p.isXtream) add(Entry(tx("Hesap bilgisi", "Account")) { accountOf = p })
        }) { menuOf = null }
    }
    accountOf?.let { p -> AccountDialog(model, p) { accountOf = null } }
    guideOf?.let { p -> GuideDialog(model, p) { guideOf = null } }
}

@Composable
private fun GuideDialog(model: AppModel, p: SavedPlaylist, onClose: () -> Unit) {
    var address by remember { mutableStateOf(p.guideUrl) }
    var shift by remember { mutableIntStateOf(p.guideShiftMinutes) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tx("Yayın akışı", "TV guide")) },
        text = {
            Column {
                Field(address, { address = it }, tx("XMLTV adresi (boş: listenin kendisi)", "XMLTV address (empty: the playlist's own)"), KeyboardType.Uri)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { shift -= 30 }) { Text("−30") }
                    Text(tx("Saat kaydırma: $shift dk", "Time shift: $shift min"))
                    TextButton(onClick = { shift += 30 }) { Text("+30") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                model.setGuide(p.id, address, shift)
                onClose()
            }) { Text(tx("Kaydet", "Save")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tx("Vazgeç", "Cancel")) } },
    )
}

@Composable
private fun SubtitleSettings(model: AppModel) {
    var choosing by remember { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }
    val language = model.data.settings.subtitleLanguage
    val none = tx("Filme bırak", "Leave it to the film")
    Section(tx("Altyazı", "Subtitles"))
    LinkRow(tx("Filmlerde altyazı dili", "Subtitle language in films"), if (language.isEmpty()) none else languageName(language, english)) { choosing = true }
    if (model.subtitleService.available) {
        val user by model.subtitleService.user.collectAsState()
        LinkRow(tx("OpenSubtitles hesabı", "OpenSubtitles account"), user ?: tx("Yok (isteğe bağlı)", "None (optional)")) { if (user == null) signingIn = true else model.subtitleService.signOut() }
        if (user != null) Text(tx("Çıkmak için dokunun.", "Tap to sign out."), color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
    }
    val s = model.data.settings
    ChoiceRow(tx("Boyut", "Size"), listOf(tx("Küçük", "Small"), tx("Normal", "Normal"), tx("Büyük", "Large"), tx("Çok büyük", "Very large")).mapIndexed { i, t -> i to t }, s.subtitleSize) { v -> model.setSettings { it.copy(subtitleSize = v) } }
    ChoiceRow(tx("Renk", "Colour"), listOf(0 to tx("Beyaz", "White"), 1 to tx("Sarı", "Yellow")), s.subtitleColor) { v -> model.setSettings { it.copy(subtitleColor = v) } }
    ChoiceRow(tx("Zemin", "Background"), listOf(0 to tx("Yok", "None"), 1 to tx("Yarı saydam", "See-through"), 2 to tx("Siyah", "Black")), s.subtitleBackground) { v -> model.setSettings { it.copy(subtitleBackground = v) } }
    Note(tx("Boyut, renk ve zemin internetten indirilen altyazılarda geçerlidir; filmin içindekileri VLC çizer.", "Size, colour and background are for subtitles downloaded here; those inside the film are drawn by VLC."))
    if (choosing) {
        LanguageDialog(language, none, { choosing = false }) {
            model.setSubtitleLanguage(it)
            choosing = false
        }
    }
    if (signingIn) SignInDialog(model) { signingIn = false }
}

@Composable
private fun SignInDialog(model: AppModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("OpenSubtitles.com") },
        text = {
            Column {
                Text(tx("Hesap yalnızca günlük indirme sınırını artırır.", "An account only raises the daily download limit."), color = Muted)
                Field(name, { name = it }, tx("Kullanıcı adı", "User name"), KeyboardType.Ascii, !working)
                Field(password, { password = it }, tx("Şifre", "Password"), KeyboardType.Password, !working)
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !working && name.isNotBlank() && password.isNotEmpty(), onClick = {
                working = true
                scope.launch {
                    try {
                        model.subtitleService.signIn(name.trim(), password)
                        onClose()
                    } catch (e: SubtitleException) {
                        problem = e.message
                    } finally {
                        working = false
                    }
                }
            }) { Text(tx("Giriş yap", "Sign in")) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tx("Vazgeç", "Cancel")) } },
    )
}

/** Cameras in the home network, kept apart from the IPTV playlists; their addresses are sent nowhere. */
@Composable
fun CamerasScreen(model: AppModel, onBack: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<Camera?>(null) }
    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenTitle(tx("IP kameralar", "IP cameras"), onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            for (c in model.cameras()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Videocam, contentDescription = null, tint = Muted)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(Cameras.shown(c), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { removing = c }) { Icon(Icons.Filled.Delete, contentDescription = tx("Sil", "Delete")) }
                }
            }
            Field(name, { name = it }, tx("Ad (isteğe bağlı)", "Name (optional)"), KeyboardType.Text)
            Field(url, { url = it }, tx("Adres (rtsp://… veya http://…)", "Address (rtsp://… or http://…)"), KeyboardType.Uri)
            Text(
                tx(
                    "Örnek: rtsp://kullanıcı:parola@192.168.1.20:554/stream. Adres yalnızca bu telefonda kalır ve kameraya doğrudan bağlanılır.",
                    "Example: rtsp://user:password@192.168.1.20:554/stream. The address stays on this phone and the camera is reached directly.",
                ),
                color = Muted, style = MaterialTheme.typography.bodySmall,
            )
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp)) }
            Button(
                onClick = {
                    problem = model.addCamera(name, url)
                    if (problem == null) {
                        name = ""
                        url = ""
                        onBack()
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).height(50.dp),
            ) { Text(tx("Kamerayı ekle", "Add the camera")) }
        }
    }
    removing?.let { c -> ConfirmDelete(c.name, tx("Kameranın adresi bu telefondan silinir.", "The camera's address is deleted from this phone."), { removing = null }) { model.removeCamera(c) } }
}

@Composable
private fun RecordingsPage(model: AppModel, onBack: () -> Unit) {
    var removing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { model.readRecordings() }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tx("Kayıtlar", "Recordings"), onBack)
        if (model.recordings.isEmpty()) {
            return@Column EmptyNote(tx("Kayıt yok. Bir kanalı izlerken kayıt düğmesine dokunun; kayıt, uygulama açık kaldıkça sürer.", "No recordings. Tap the record button while watching a channel; it records as long as the app stays open."))
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (r in model.recordings) {
                Row(Modifier.fillMaxWidth().clickable { model.watchRecording(r) }.heightIn(min = 56.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name.substringBeforeLast('.'), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${r.bytes / 1_000_000} MB", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { model.device.shareRecording(r.name) }) { Icon(Icons.Filled.Share, contentDescription = tx("Paylaş", "Share")) }
                    IconButton(onClick = { removing = r.name }) { Icon(Icons.Filled.Delete, contentDescription = tx("Sil", "Delete")) }
                }
            }
        }
    }
    val file = model.recordings.firstOrNull { it.name == removing } ?: return
    ConfirmDelete(file.name, tx("Kayıt kalıcı olarak silinir.", "The recording is deleted for good."), { removing = null }) { model.deleteRecording(file) }
}

@Composable
private fun SaveButton(model: AppModel) {
    var asking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    TextButton(onClick = { asking = true }) { Text(tx("Yedekle", "Back up")) }
    if (asking) {
        PasswordDialog(
            tx("Yedek parolası", "Backup password"),
            tx("Yedekte giriş bilgileri de var. Parola koyarsanız dosya şifrelenir; boş bırakırsanız herkes okuyabilir.", "The backup holds your logins. With a password the file is encrypted; without one anyone can read it."),
            tx("Yedekle", "Back up"), required = false, onClose = { asking = false },
        ) { scope.launch { model.saveBackup(it) } }
    }
}

@Composable
fun RestoreButton(model: AppModel) {
    /** An encrypted file that waits for its password. */
    var waiting by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    TextButton(onClick = {
        model.device.pickText { text ->
            if (text != null) {
                scope.launch {
                    try {
                        model.restoreBackup(text, "")
                    } catch (_: BackupPasswordNeeded) {
                        waiting = text
                    }
                }
            }
        }
    }) { Text(tx("Yedekten yükle", "Restore a backup")) }
    waiting?.let { text ->
        PasswordDialog(tx("Yedek parolası", "Backup password"), tx("Bu yedek şifreli.", "This backup is encrypted."), tx("Yükle", "Restore"), required = true, onClose = { waiting = null }) {
            scope.launch { model.restoreBackup(text, it) }
        }
    }
}

@Composable
private fun PasswordDialog(title: String, note: String, action: String, required: Boolean, onClose: () -> Unit, onDone: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column {
                Text(note, color = Muted)
                Field(password, { password = it }, tx("Parola", "Password"), KeyboardType.Password)
            }
        },
        confirmButton = {
            TextButton(enabled = !required || password.isNotEmpty(), onClick = {
                onClose()
                onDone(password)
            }) { Text(action) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tx("Vazgeç", "Cancel")) } },
    )
}

@Composable
private fun About(model: AppModel) {
    Section(tx("Hakkında", "About"))
    val browser = LocalUriHandler.current
    Text("ELM IPTV $APP_VERSION", modifier = Modifier.padding(horizontal = 16.dp))
    Text(
        tx(
            "Açık kaynak (GPL-3.0-or-later). Video, VideoLAN'ın VLCKit kitaplığıyla oynatılır (LGPL-2.1-or-later).",
            "Open source (GPL-3.0-or-later). Video is played with VideoLAN's VLCKit library (LGPL-2.1-or-later).",
        ),
        color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    Row(Modifier.padding(horizontal = 8.dp)) {
        TextButton(onClick = { browser.openUri("https://github.com/TA3HX/elm-iptv") }) { Text(tx("Kaynak kodu", "Source code")) }
        if (model.updateUrl.isNotEmpty()) TextButton(onClick = { model.checkVersion(asked = true) }) { Text(tx("Güncelleme", "Update")) }
        TextButton(onClick = { browser.openUri("https://code.videolan.org/videolan/VLCKit") }) { Text("VLCKit") }
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
fun Section(title: String) =
    Text(title, color = Accent, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp))
