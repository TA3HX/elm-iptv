package io.github.ta3hrj.elm.ui

import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.ta3hrj.elm.container
import io.github.ta3hrj.elm.core.SubtitleException
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.ui.touch.Button
import io.github.ta3hrj.elm.ui.touch.OutlinedButton
import kotlinx.coroutines.launch

private val PanelColor = Color(0xF2161B22)
private val PanelMuted = Color(0xFFB8C2D0)

/**
 * Moves the subtitles against the picture. Sits at the top without dimming, so the result shows at once.
 * [onChange] gets the new shift; positive is later.
 */
@Composable
fun SubtitleTimingDialog(initialMs: Long, label: (Long) -> String, onChange: (Long) -> Unit, onDismiss: () -> Unit) {
    var offset by remember { mutableLongStateOf(initialMs) }
    val first = remember { FocusRequester() }
    fun move(by: Long) {
        offset = (offset + by).coerceIn(-MAX_SHIFT_MS, MAX_SHIFT_MS)
        onChange(offset)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            window?.setDimAmount(0f)
        }
        Column(
            Modifier.padding(16.dp).widthIn(max = 640.dp).clip(RoundedCornerShape(14.dp)).background(PanelColor).padding(16.dp).ignoreHeldConfirm(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                tx("Altyazı zamanlaması: ${label(offset)} sn", "Subtitle timing: ${label(offset)} s"),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White,
            )
            Text(
                tx("Yazı sesten önce çıkıyorsa + ile geciktirin.", "If the text comes before the speech, delay it with +."),
                style = MaterialTheme.typography.bodySmall, color = PanelMuted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { move(-1_000) }) { Text(tx("−1 sn", "−1 s")) }
                OutlinedButton(onClick = { move(-250) }) { Text("−¼") }
                OutlinedButton(onClick = { move(250) }, modifier = Modifier.focusRequester(first)) { Text("+¼") }
                OutlinedButton(onClick = { move(1_000) }) { Text(tx("+1 sn", "+1 s")) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { move(-offset) }) { Text(tx("Sıfırla", "Reset")) }
                Button(onClick = onDismiss) { Text(tx("Tamam", "Done")) }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/** Sign in to OpenSubtitles.com with the user's own (free) account, for more downloads a day. */
@Composable
fun SubtitleAccountDialog(onDone: () -> Unit, onDismiss: () -> Unit) {
    val subtitles = LocalContext.current.container.onlineSubtitles
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val nameField = remember { FocusRequester() }
    val passwordField = remember { FocusRequester() }
    val submitButton = remember { FocusRequester() }
    fun submit() {
        if (busy || name.isBlank() || password.isEmpty()) return
        busy = true
        error = null
        scope.launch {
            try {
                subtitles.signIn(name.trim(), password)
                onDismiss()
                onDone()
            } catch (e: SubtitleException) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(480.dp).clip(RoundedCornerShape(14.dp)).background(PanelColor).padding(24.dp).ignoreHeldConfirm(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(tx("OpenSubtitles hesabı", "OpenSubtitles account"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(
                tx("Kendi ücretsiz hesabınızla günlük indirme hakkınız artar. opensubtitles.com adresinden açabilirsiniz. Bilgiler bu cihazda kalır, yalnızca OpenSubtitles'a gönderilir.",
                    "Your own free account raises the daily download limit. Create one at opensubtitles.com. The login stays on this device and is only sent to OpenSubtitles."),
                style = MaterialTheme.typography.bodySmall, color = PanelMuted,
            )
            TvTextField(
                name, { name = it }, Modifier.fillMaxWidth(), label = tx("Kullanıcı adı (e-posta değil)", "User name (not the email)"),
                imeAction = ImeAction.Next, autoCorrect = false, focusRequester = nameField, onImeAction = { runCatching { passwordField.requestFocus() } },
            )
            TvTextField(
                password, { password = it }, Modifier.fillMaxWidth(), label = tx("Parola", "Password"), isPassword = true,
                focusRequester = passwordField, onImeAction = { runCatching { submitButton.requestFocus() } },
            )
            error?.let { Text(it, color = Color(0xFFFFB4A9), style = MaterialTheme.typography.bodyMedium) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = ::submit, modifier = Modifier.focusRequester(submitButton)) {
                    Text(if (busy) tx("Giriş yapılıyor…", "Signing in…") else tx("Giriş yap", "Sign in"))
                }
                OutlinedButton(onClick = onDismiss) { Text(tx("Vazgeç", "Cancel")) }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { nameField.requestFocus() } }
}

private const val MAX_SHIFT_MS = 120_000L
