package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.WebUrl
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.APP_VERSION
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.SavedPlaylist
import kotlinx.coroutines.launch

@Composable
fun WelcomeScreen(model: AppModel) {
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Emblem(Modifier.size(88.dp))
        Spacer(Modifier.height(8.dp))
        Text("ELM IPTV", style = MaterialTheme.typography.headlineMedium)
        Text(
            tx("Kendi IPTV listenizi oynatır. Uygulamanın içinde kanal yoktur.", "Plays your own IPTV playlist. The app itself has no channels."),
            color = Muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(vertical = 8.dp),
        )
        AddPlaylistForm(model) {}
        TextButton(onClick = { model.setLanguage(if (tx("tr", "en") == "tr") "en" else "tr") }) { Text(tx("English", "Türkçe")) }
    }
}

/** Xtream login or M3U address; the playlist is kept only when it opens. */
@Composable
fun ColumnScope.AddPlaylistForm(model: AppModel, onAdded: () -> Unit) {
    var xtream by rememberSaveable { mutableStateOf(true) }
    var name by rememberSaveable { mutableStateOf("") }
    var server by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Row(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
        FilterChip(xtream, { xtream = true }, label = { Text("Xtream Codes") }, enabled = !working)
        Spacer(Modifier.width(8.dp))
        FilterChip(!xtream, { xtream = false }, label = { Text(tx("M3U adresi", "M3U address")) }, enabled = !working)
    }
    if (xtream) {
        Field(server, { server = it }, tx("Sunucu (http://adres:port)", "Server (http://address:port)"), KeyboardType.Uri, !working)
        Field(username, { username = it }, tx("Kullanıcı adı", "User name"), KeyboardType.Ascii, !working)
        Field(password, { password = it }, tx("Şifre", "Password"), KeyboardType.Password, !working)
    } else {
        Field(url, { url = it }, tx("Liste adresi (http://…)", "Playlist address (http://…)"), KeyboardType.Uri, !working)
    }
    Field(name, { name = it }, tx("Ad (isteğe bağlı)", "Name (optional)"), KeyboardType.Text, !working)
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(vertical = 6.dp)) }
    Button(
        enabled = !working && if (xtream) server.isNotBlank() && username.isNotBlank() && password.isNotBlank() else url.isNotBlank(),
        onClick = {
            val draft = SavedPlaylist(
                id = 0,
                name = name.trim().ifEmpty { defaultName(if (xtream) server else url) },
                type = if (xtream) SavedPlaylist.TYPE_XTREAM else SavedPlaylist.TYPE_M3U,
                url = if (xtream) "" else url.trim(),
                server = if (xtream) server.trim() else "",
                username = if (xtream) username.trim() else "",
                password = if (xtream) password.trim() else "",
            )
            working = true
            problem = null
            scope.launch {
                problem = model.addPlaylist(draft)
                working = false
                if (problem == null) onAdded()
            }
        },
        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(top = 10.dp).height(50.dp),
    ) {
        if (working) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text(tx("Listeyi ekle", "Add the playlist"))
    }
}

/** The server's name without "www.", as a name for the playlist. */
internal fun defaultName(address: String): String {
    val text = address.trim().let { if ("://" in it) it else "http://$it" }
    val host = WebUrl.parse(text)?.host?.removePrefix("www.")
    return host ?: tx("Listem", "My playlist")
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, type: KeyboardType, enabled: Boolean) {
    val secret = type == KeyboardType.Password
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(
            keyboardType = type,
            autoCorrectEnabled = false,
            capitalization = if (type == KeyboardType.Text) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
        ),
        visualTransformation = if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (!secret) null else {
            {
                IconButton(onClick = { shown = !shown }) {
                    Icon(if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = tx("Şifreyi göster", "Show the password"))
                }
            }
        },
        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(vertical = 3.dp),
    )
}

@Composable
fun SettingsScreen(model: AppModel) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<SavedPlaylist?>(null) }
    if (adding) {
        Column(Modifier.fillMaxSize().imePadding()) {
            ScreenTitle(tx("Liste ekle", "Add a playlist")) { adding = false }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) { AddPlaylistForm(model) { adding = false } }
        }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(tx("Ayarlar", "Settings"))
        Section(tx("Listeler", "Playlists"))
        for (p in model.data.playlists) {
            Row(
                Modifier.fillMaxWidth().clickable { model.selectPlaylist(p.id) }.heightIn(min = 56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = p.id == model.playlist?.id, onClick = { model.selectPlaylist(p.id) })
                Column(Modifier.weight(1f)) {
                    Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (p.type == SavedPlaylist.TYPE_XTREAM) "Xtream Codes" else "M3U", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                if (p.id == model.playlist?.id) {
                    IconButton(onClick = { model.refresh() }, enabled = model.busy == null) { Icon(Icons.Filled.Refresh, contentDescription = tx("Yenile", "Refresh")) }
                }
                IconButton(onClick = { removing = p }) { Icon(Icons.Filled.Delete, contentDescription = tx("Sil", "Delete")) }
            }
        }
        TextButton(onClick = { adding = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(tx("Liste ekle", "Add a playlist"))
        }

        Section(tx("Görünüm", "Display"))
        SwitchRow(tx("Yetişkin kategorilerini gizle", "Hide adult categories"), model.data.settings.hideAdult) { model.setHideAdult(it) }
        Section(tx("Dil", "Language"))
        Row(Modifier.padding(horizontal = 16.dp)) {
            for ((code, label) in listOf("system" to tx("Telefonun dili", "Phone's language"), "tr" to "Türkçe", "en" to "English")) {
                FilterChip(model.data.settings.language == code, { model.setLanguage(code) }, label = { Text(label) }, modifier = Modifier.padding(end = 8.dp))
            }
        }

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
            TextButton(onClick = { browser.openUri("https://code.videolan.org/videolan/VLCKit") }) { Text("VLCKit") }
        }
        Spacer(Modifier.height(24.dp))
    }
    removing?.let { p ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(tx("${p.name} silinsin mi?", "Delete ${p.name}?")) },
            text = { Text(tx("Listenin girişi ve favorileri bu telefondan silinir.", "Its login and favorites are deleted from this phone.")) },
            confirmButton = {
                TextButton(onClick = {
                    model.removePlaylist(p.id)
                    removing = null
                }) { Text(tx("Sil", "Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(tx("Vazgeç", "Cancel")) } },
        )
    }
}

@Composable
private fun Section(title: String) =
    Text(title, color = Accent, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp))

@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(on, onChange)
    }
}
