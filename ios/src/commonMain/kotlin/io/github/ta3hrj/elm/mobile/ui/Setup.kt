package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.WebUrl
import io.github.ta3hrj.elm.core.label
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.SavedPlaylist
import kotlinx.coroutines.launch

@Composable
fun WelcomeScreen(model: AppModel) {
    var cameras by rememberSaveable { mutableStateOf(false) }
    if (cameras) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { CamerasScreen(model) { cameras = false } }
        return
    }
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
        TextButton(onClick = { cameras = true }) { Text(tx("Yalnızca IP kamera ekle", "Only add an IP camera")) }
        RestoreButton(model)
        TextButton(onClick = { model.setLanguage(if (tx("tr", "en") == "tr") "en" else "tr") }) { Text(tx("English", "Türkçe")) }
    }
}

/** Xtream login or M3U address, new or of [editing]; it is kept only when the playlist opens. */
@Composable
fun ColumnScope.AddPlaylistForm(model: AppModel, editing: SavedPlaylist? = null, onAdded: () -> Unit) {
    var xtream by rememberSaveable { mutableStateOf(editing?.isXtream ?: true) }
    var name by rememberSaveable { mutableStateOf(editing?.name.orEmpty()) }
    var server by rememberSaveable { mutableStateOf(editing?.server.orEmpty()) }
    var username by rememberSaveable { mutableStateOf(editing?.username.orEmpty()) }
    var password by remember { mutableStateOf(editing?.password.orEmpty()) }
    var url by rememberSaveable { mutableStateOf(editing?.url.orEmpty()) }
    var userAgent by rememberSaveable { mutableStateOf(editing?.userAgent.orEmpty()) }
    var hls by rememberSaveable { mutableStateOf(editing?.liveFormat == "m3u8") }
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
    if (editing != null) {
        if (xtream) SwitchRow(tx("Kanalları HLS (m3u8) olarak iste", "Ask for channels as HLS (m3u8)"), hls) { hls = it }
        Field(userAgent, { userAgent = it }, tx("User-Agent (boş: varsayılan)", "User-Agent (empty: the usual one)"), KeyboardType.Ascii, !working)
    }
    Field(name, { name = it }, tx("Ad (isteğe bağlı)", "Name (optional)"), KeyboardType.Text, !working)
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(vertical = 6.dp)) }
    Button(
        enabled = !working && if (xtream) server.isNotBlank() && username.isNotBlank() && password.isNotBlank() else url.isNotBlank(),
        onClick = {
            val draft = (editing ?: SavedPlaylist(0, "", "")).copy(
                name = name.trim().ifEmpty { defaultName(if (xtream) server else url) },
                type = if (xtream) SavedPlaylist.TYPE_XTREAM else SavedPlaylist.TYPE_M3U,
                url = if (xtream) "" else url.trim(),
                server = if (xtream) server.trim() else "",
                username = if (xtream) username.trim() else "",
                password = if (xtream) password.trim() else "",
                userAgent = userAgent.trim().ifEmpty { null },
                liveFormat = if (hls) "m3u8" else "ts",
            )
            working = true
            problem = null
            scope.launch {
                problem = if (editing == null) model.addPlaylist(draft) else model.editPlaylist(draft)
                working = false
                if (problem == null) onAdded()
            }
        },
        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(top = 10.dp).height(50.dp),
    ) {
        if (working) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text(if (editing == null) tx("Listeyi ekle", "Add the playlist") else tx("Kaydet", "Save"))
    }
}

/** The server's name without "www.", as a name for the playlist. */
internal fun defaultName(address: String): String {
    val text = address.trim().let { if ("://" in it) it else "http://$it" }
    val host = WebUrl.parse(text)?.host?.removePrefix("www.")
    return host ?: tx("Listem", "My playlist")
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, type: KeyboardType, enabled: Boolean = true) {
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
                    Icon(if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (shown) tx("Şifreyi gizle", "Hide the password") else tx("Şifreyi göster", "Show the password"))
                }
            }
        },
        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(vertical = 3.dp),
    )
}
