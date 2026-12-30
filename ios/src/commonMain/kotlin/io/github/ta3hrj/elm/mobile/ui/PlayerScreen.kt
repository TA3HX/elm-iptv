package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.Playback
import io.github.ta3hrj.elm.mobile.Track
import io.github.ta3hrj.elm.mobile.Watching
import kotlinx.coroutines.delay

/** Upright: the picture above, the channel list below. Sideways: the picture alone. */
@Composable
fun PlayerScreen(model: AppModel, watching: Watching, rotate: (Boolean) -> Unit) {
    // One video surface that moves between the two layouts, so turning the phone does not restart the picture.
    val surface = remember { movableContentOf { model.engine.Surface(Modifier.fillMaxSize()) } }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val landscape = maxWidth > maxHeight
        if (landscape) {
            Video(model, watching, landscape = true, rotate = rotate, modifier = Modifier.fillMaxSize(), surface = surface)
        } else {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
                Video(model, watching, landscape = false, rotate = rotate, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f), surface = surface)
                Box(Modifier.weight(1f).fillMaxWidth().background(Background)) {
                    val at = watching.list.indexOfFirst { it.streamUrl == watching.channel.streamUrl }.coerceAtLeast(0)
                    ChannelList(model, watching.list, rememberLazyListState(at), playing = watching.channel.streamUrl)
                }
            }
        }
    }
}

@Composable
private fun Video(model: AppModel, watching: Watching, landscape: Boolean, rotate: (Boolean) -> Unit, modifier: Modifier, surface: @Composable () -> Unit) {
    var controls by remember { mutableStateOf(true) }
    // Counts touches: every touch starts the time to hide again.
    var touched by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val state = model.playback.state
    LaunchedEffect(controls, touched, menu, state, watching.channel) {
        if (controls && !menu && state == Playback.State.PLAYING) {
            delay(4_000)
            controls = false
        }
    }
    LaunchedEffect(watching.channel) { controls = true }
    Box(modifier) {
        surface()
        Box(
            Modifier.fillMaxSize()
                .semantics { contentDescription = tx("Video", "Video") }
                .clickable(remember { MutableInteractionSource() }, indication = null) { controls = !controls },
        )
        val shown = controls || state != Playback.State.PLAYING
        if (shown) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
            Box(Modifier.fillMaxSize().then(if (landscape) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)) {
                Row(Modifier.fillMaxWidth().align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically) {
                    Control(Icons.AutoMirrored.Filled.ArrowBack, tx("Kapat", "Close")) {
                        if (landscape) rotate(false)
                        model.stopWatching()
                    }
                    Text(watching.channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(end = 12.dp))
                }
                Middle(model, state, Modifier.align(Alignment.Center)) { touched++ }
                Row(Modifier.align(Alignment.BottomEnd)) {
                    val playing = state == Playback.State.PLAYING
                    if (playing) {
                        TrackMenu(Icons.Filled.Audiotrack, tx("Ses", "Audio"), { model.engine.audioTracks() }, onOpen = { menu = it }) { model.engine.selectAudio(it) }
                        TrackMenu(Icons.Filled.Subtitles, tx("Altyazı", "Subtitles"), { model.engine.subtitleTracks() }, onOpen = { menu = it }) { model.engine.selectSubtitle(it) }
                    }
                    if (landscape) {
                        val fill = model.data.settings.fillScreen
                        Control(Icons.Filled.AspectRatio, if (fill) tx("Sığdır", "Fit") else tx("Ekranı doldur", "Fill the screen")) {
                            touched++
                            model.setFillScreen(!fill)
                        }
                    }
                    Control(
                        if (landscape) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                        if (landscape) tx("Tam ekrandan çık", "Leave full screen") else tx("Tam ekran", "Full screen"),
                    ) { rotate(!landscape) }
                }
            }
        }
    }
}

@Composable
private fun Middle(model: AppModel, state: Playback.State, modifier: Modifier, onTouch: () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Control(Icons.Filled.SkipPrevious, tx("Önceki kanal", "Previous channel"), 36) {
                onTouch()
                model.zap(-1)
            }
            Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                when (state) {
                    Playback.State.PLAYING -> Control(Icons.Filled.Pause, tx("Duraklat", "Pause"), 48) { model.playback.togglePause() }
                    Playback.State.OPENING, Playback.State.RECONNECTING, Playback.State.IDLE -> CircularProgressIndicator(Modifier.size(44.dp))
                    Playback.State.PAUSED, Playback.State.FAILED -> Control(Icons.Filled.PlayArrow, tx("Oynat", "Play"), 48) { model.playback.togglePause() }
                }
            }
            Control(Icons.Filled.SkipNext, tx("Sonraki kanal", "Next channel"), 36) {
                onTouch()
                model.zap(+1)
            }
        }
        val note = when (state) {
            Playback.State.RECONNECTING -> tx("Yeniden bağlanıyor…", "Reconnecting…")
            Playback.State.FAILED -> tx("Kanal açılamadı. Yeniden denemek için oynat'a dokunun.", "The channel did not open. Tap play to try again.")
            else -> null
        }
        if (note != null) Text(note, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp))
    }
}

@Composable
private fun Control(icon: ImageVector, label: String, size: Int = 24, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(maxOf(48, size + 16).dp)) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(size.dp))
    }
}

/** Audio or subtitle choices; nothing is shown when the channel has none. */
@Composable
private fun TrackMenu(icon: ImageVector, label: String, tracks: () -> List<Track>, onOpen: (Boolean) -> Unit, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf<List<Track>?>(null) }
    fun close() {
        open = null
        onOpen(false)
    }
    Box {
        Control(icon, label) {
            open = tracks()
            onOpen(true)
        }
        DropdownMenu(open != null, { close() }, containerColor = Panel) {
            val list = open.orEmpty()
            if (list.isEmpty()) DropdownMenuItem(text = { Text(tx("Seçenek yok", "No choices"), color = Muted) }, onClick = { close() })
            for (t in list) {
                DropdownMenuItem(
                    text = { Text((if (t.selected) "✓ " else "") + t.name) },
                    onClick = {
                        onSelect(t.id)
                        close()
                    },
                )
            }
        }
    }
}
