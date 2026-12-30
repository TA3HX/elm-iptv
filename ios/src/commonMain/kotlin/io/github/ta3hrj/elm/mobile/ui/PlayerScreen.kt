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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.label
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.AppModel.Companion.two
import io.github.ta3hrj.elm.mobile.ExternalPlayer
import io.github.ta3hrj.elm.mobile.Guard
import io.github.ta3hrj.elm.mobile.MobileSettings
import io.github.ta3hrj.elm.mobile.Playback
import io.github.ta3hrj.elm.mobile.Playback.State
import io.github.ta3hrj.elm.mobile.Track
import io.github.ta3hrj.elm.mobile.Watching
import io.github.ta3hrj.elm.mobile.addToMulti
import io.github.ta3hrj.elm.mobile.episodeMark
import io.github.ta3hrj.elm.mobile.openExternally
import kotlinx.coroutines.delay
import kotlinx.serialization.json.add

/** Upright: the picture above, the channels, guide or subtitles below. Sideways: the picture alone. */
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
                Box(Modifier.weight(1f).fillMaxWidth().background(Background)) { Below(model, watching) }
            }
        }
    }
}

/** What is under the picture when the phone is upright. */
@Composable
private fun Below(model: AppModel, watching: Watching) {
    when (watching) {
        is Watching.Live -> Column {
            var guide by rememberSaveable { mutableStateOf(false) }
            if (model.playlist?.isCameras != true) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    FilterChip(!guide, { guide = false }, label = { Text(tx("Kanallar", "Channels")) }, modifier = Modifier.padding(end = 8.dp))
                    FilterChip(guide, { guide = true }, label = { Text(tx("Yayın akışı", "TV guide")) })
                }
            }
            if (guide) {
                key(watching.channel.streamUrl) { GuideList(model, watching.channel) }
            } else {
                val at = watching.list.indexOfFirst { it.streamUrl == watching.channel.streamUrl }.coerceAtLeast(0)
                ChannelList(model, watching.list, rememberLazyListState(at), playing = watching.channel.streamUrl)
            }
        }
        is Watching.Archive -> Column {
            TextButton(onClick = { model.watch(watching.channel, listOf(watching.channel)) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(tx("Canlı yayına dön", "Back to live")) }
            GuideList(model, watching.channel, playing = watching.programme.start)
        }
        is Watching.Film -> Column {
            model.nextEpisode()?.let { next ->
                TextButton(onClick = { model.watchFilm(next) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(tx("Sonraki bölüm: ", "Next episode: ") + episodeMark(next.episode!!)) }
            }
            model.subtitles?.let { SubtitlePanel(model, it) }
        }
        is Watching.Recording -> Unit
    }
}

@Composable
private fun Video(model: AppModel, watching: Watching, landscape: Boolean, rotate: (Boolean) -> Unit, modifier: Modifier, surface: @Composable () -> Unit) {
    var controls by remember { mutableStateOf(true) }
    // Counts touches: every touch starts the time to hide again.
    var touched by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var subtitlePanel by remember(watching) { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    val live = watching as? Watching.Live
    val state = model.playback.state
    LaunchedEffect(controls, touched, menu, state, watching) {
        if (controls && !menu && state == Playback.State.PLAYING) {
            delay(4_000)
            controls = false
        }
    }
    LaunchedEffect(watching) { controls = true }
    val shown = controls || state != Playback.State.PLAYING
    Box(modifier) {
        surface()
        // Only read here, so the time does not draw the whole screen again.
        model.subtitles?.let { SubtitleLines({ it.lines(model.playback.position) }, model.data.settings, landscape, Modifier.align(Alignment.BottomCenter).padding(bottom = if (shown) 48.dp else 0.dp)) }
        Box(
            Modifier.fillMaxSize()
                .semantics { contentDescription = tx("Video", "Video") }
                .clickable(remember { MutableInteractionSource() }, indication = null) { controls = !controls },
        )
        if (shown) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
            Box(Modifier.fillMaxSize().then(if (landscape) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)) {
                Row(Modifier.fillMaxWidth().align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically) {
                    Control(Icons.AutoMirrored.Filled.ArrowBack, tx("Kapat", "Close")) {
                        if (landscape) rotate(false)
                        model.stopWatching()
                    }
                    Text(watching.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(end = 12.dp))
                    model.guard.sleepAt?.let { Text(clock(it), color = Gold, style = MaterialTheme.typography.labelMedium) }
                    Control(Icons.Filled.MoreVert, tx("Diğer", "More")) { more = true }
                }
                Middle(model, live != null, state, Modifier.align(Alignment.Center)) { touched++ }
                Row(Modifier.fillMaxWidth().align(Alignment.BottomEnd), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    val playing = state == Playback.State.PLAYING
                    if (live == null) SeekBar(model.playback, Modifier.weight(1f)) { touched++ }
                    if (model.canRecord && (playing || model.recording)) {
                        val on = model.recording
                        Control(if (on) Icons.Filled.StopCircle else Icons.Filled.FiberManualRecord, if (on) tx("Kaydı durdur", "Stop recording") else tx("Kaydet", "Record"), tint = Recording) {
                            touched++
                            model.toggleRecording()
                        }
                    }
                    if (playing) {
                        TrackMenu(Icons.Filled.Audiotrack, tx("Ses", "Audio"), { model.engine.audioTracks() }, onOpen = { menu = it }) { model.engine.selectAudio(it) }
                        // A film's subtitles have a panel of their own, always open when the phone is upright.
                        if (model.subtitles == null) TrackMenu(Icons.Filled.Subtitles, tx("Altyazı", "Subtitles"), { model.engine.subtitleTracks() }, onOpen = { menu = it }) { model.engine.selectSubtitle(it) }
                        else if (landscape) Control(Icons.Filled.Subtitles, tx("Altyazı", "Subtitles")) { subtitlePanel = true }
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
        model.upNext?.let { UpNext(model, it, Modifier.align(Alignment.Center)) }
        if (more) PlayerMenu(model, watching) { more = false }
        if (model.recording) RecordingMark(model, state, Modifier.align(Alignment.TopEnd).padding(top = if (shown) 56.dp else 16.dp, end = 16.dp))
        model.subtitles?.takeIf { landscape && subtitlePanel }?.let { subtitles ->
            Column(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(380.dp).background(Background.copy(alpha = 0.94f)).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))) {
                TextButton(onClick = { subtitlePanel = false }) { Text(tx("Kapat", "Close")) }
                SubtitlePanel(model, subtitles, Modifier.weight(1f))
            }
        }
    }
}

/** How long and how much has been written, or that there is a break. */
@Composable
private fun RecordingMark(model: AppModel, state: Playback.State, modifier: Modifier) {
    val seconds = model.recordedMs / 1000
    val time = "${seconds / 60}:${AppModel.two((seconds % 60).toInt())}"
    val text = if (state == Playback.State.PLAYING) "$time · ${model.recordedBytes / 1_000_000} MB" else tx("Kesinti · $time", "Interrupted · $time")
    Row(modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.FiberManualRecord, contentDescription = tx("Kaydediliyor", "Recording"), tint = Recording, modifier = Modifier.padding(end = 6.dp).size(14.dp))
        Text(text, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

private val Recording = Color(0xFFFF5A6E)

/** The next episode starts by itself unless it is stopped here. */
@Composable
private fun UpNext(model: AppModel, next: Watching.Film, modifier: Modifier) {
    Column(modifier.padding(16.dp).background(Background.copy(alpha = 0.94f), MaterialTheme.shapes.medium).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(tx("Sonraki bölüm ${model.upNextIn} sn içinde", "Next episode in ${model.upNextIn} s"))
        Text(next.title, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        Row {
            TextButton(onClick = { model.cancelNext() }) { Text(tx("Vazgeç", "Cancel")) }
            TextButton(onClick = { model.watchFilm(next, fromStart = true) }) { Text(tx("Şimdi oynat", "Play now")) }
        }
    }
}

private enum class More { MENU, SPEED, DELAY, SLEEP, PLAYER }

/** What is needed less often than the buttons on the picture. */
@Composable
private fun PlayerMenu(model: AppModel, watching: Watching, onClose: () -> Unit) {
    var page by remember { mutableStateOf(More.MENU) }
    val live = watching as? Watching.Live
    when (page) {
        More.MENU -> MenuDialog(watching.title, buildList {
            if (live != null) {
                model.fromStart(live.channel)?.let { p -> add(Entry(tx("Programı baştan izle", "Watch the programme from its start")) { model.watchArchive(live.channel, p) }) }
                model.previous?.let { p -> add(Entry(tx("Önceki: ", "Back to ") + p.channel.name) { model.watch(p.channel, p.list) }) }
                add(Entry(tx("Çoklu ekran", "Side by side")) { model.addToMulti(live.channel) })
            } else {
                add(Entry(tx("Hız: ", "Speed: ") + "${model.speed}×", stays = true) { page = More.SPEED })
            }
            add(Entry(tx("Ses gecikmesi: ", "Sound delay: ") + delayLabel(model.data.settings.audioDelayMs), stays = true) { page = More.DELAY })
            add(Entry(tx("Uyku zamanlayıcısı", "Sleep timer") + (model.guard.sleepAt?.let { ": " + clock(it) } ?: ""), stays = true) { page = More.SLEEP })
            if (watching !is Watching.Recording) add(Entry(tx("Başka oynatıcıda aç…", "Open in another player…"), stays = true) { page = More.PLAYER })
        }, onClose)
        More.SPEED -> ChoiceDialog(tx("Hız", "Speed"), AppModel.SPEEDS.map { it to "$it×" }, model.speed, onClose) { model.changeSpeed(it) }
        More.DELAY -> DelayDialog(model, onClose)
        More.SLEEP -> ChoiceDialog(tx("Uyku zamanlayıcısı", "Sleep timer"), listOf<Pair<Int?, String>>(null to tx("Kapalı", "Off")) + Guard.SLEEP_MINUTES.map { it to tx("$it dakika", "$it minutes") }, if (model.guard.sleepAt == null) null else -1, onClose) { model.guard.sleepIn(it) }
        More.PLAYER -> MenuDialog(tx("Başka oynatıcıda aç", "Open in another player"), ExternalPlayer.entries.map { p -> Entry(p.label) { model.openExternally(p) } }, onClose)
    }
}

/** Heard at once, so the lips can be watched while changing it. */
@Composable
private fun DelayDialog(model: AppModel, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(tx("Ses gecikmesi", "Sound delay")) },
    text = {
        val ms = model.data.settings.audioDelayMs
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { model.setAudioDelay(ms - 50) }) { Text("−50") }
            Text(delayLabel(ms), textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            TextButton(onClick = { model.setAudioDelay(ms + 50) }) { Text("+50") }
        }
    },
    confirmButton = { TextButton(onClick = onClose) { Text(tx("Tamam", "OK")) } },
    dismissButton = { TextButton(onClick = { model.setAudioDelay(0) }) { Text(tx("Sıfırla", "Reset")) } },
)

private val SUBTITLE_SCALES = listOf(0.8f, 1f, 1.3f, 1.6f)

@Composable
private fun SubtitleLines(text: () -> String, look: MobileSettings, large: Boolean, modifier: Modifier) {
    val lines by remember(text) { derivedStateOf(text) }
    if (lines.isEmpty()) return
    val base = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium
    val scale = SUBTITLE_SCALES.getOrElse(look.subtitleSize) { 1f }
    val background = when (look.subtitleBackground) { 0 -> Color.Transparent; 2 -> Color.Black; else -> Color.Black.copy(alpha = 0.6f) }
    Text(
        lines, color = if (look.subtitleColor == 1) Color(0xFFFFE14D) else Color.White, textAlign = TextAlign.Center,
        style = base.copy(fontSize = base.fontSize * scale, lineHeight = base.lineHeight * scale, shadow = Shadow(Color.Black, Offset(1f, 1f), 6f)),
        modifier = modifier.padding(horizontal = 24.dp, vertical = if (large) 28.dp else 10.dp).background(background).padding(horizontal = 6.dp),
    )
}

/** Where the film is; nothing to drag while its length is not known. */
@Composable
private fun SeekBar(playback: Playback, modifier: Modifier, onTouch: () -> Unit) {
    var dragged by remember { mutableStateOf<Float?>(null) }
    val duration = playback.duration
    Row(modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        val at = dragged?.let { (it * duration).toLong() } ?: playback.position
        Text(length(at), color = Color.White, style = MaterialTheme.typography.labelMedium)
        if (duration > 0) {
            Slider(
                value = dragged ?: (playback.position.toFloat() / duration).coerceIn(0f, 1f),
                onValueChange = {
                    dragged = it
                    onTouch()
                },
                onValueChangeFinished = {
                    dragged?.let { playback.seek((it * duration).toLong()) }
                    dragged = null
                },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { contentDescription = tx("Konum", "Position") },
            )
            Text(length(duration), color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Middle(model: AppModel, live: Boolean, state: Playback.State, modifier: Modifier, onTouch: () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Control(if (live) Icons.Filled.SkipPrevious else Icons.Filled.Replay10, if (live) tx("Önceki kanal", "Previous channel") else tx("10 saniye geri", "Back 10 seconds"), 36) {
                onTouch()
                if (live) model.zap(-1) else model.playback.run { seek(position - 10_000) }
            }
            Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                when (state) {
                    Playback.State.PLAYING -> Control(Icons.Filled.Pause, tx("Duraklat", "Pause"), 48) { model.togglePause() }
                    Playback.State.OPENING, Playback.State.RECONNECTING, Playback.State.IDLE -> CircularProgressIndicator(Modifier.size(44.dp))
                    Playback.State.PAUSED, Playback.State.FAILED, Playback.State.ENDED -> Control(Icons.Filled.PlayArrow, tx("Oynat", "Play"), 48) { model.togglePause() }
                }
            }
            Control(if (live) Icons.Filled.SkipNext else Icons.Filled.Forward10, if (live) tx("Sonraki kanal", "Next channel") else tx("10 saniye ileri", "Forward 10 seconds"), 36) {
                onTouch()
                if (live) model.zap(+1) else model.playback.run { seek(position + 10_000) }
            }
        }
        val note = when (state) {
            Playback.State.RECONNECTING -> tx("Yeniden bağlanıyor…", "Reconnecting…")
            Playback.State.FAILED -> tx("Yayın açılamadı. Yeniden denemek için oynat'a dokunun.", "The stream did not open. Tap play to try again.")
            else -> null
        }
        if (note != null) Text(note, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp))
    }
}

@Composable
private fun Control(icon: ImageVector, label: String, size: Int = 24, tint: Color = Color.White, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(maxOf(48, size + 16).dp)) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(size.dp))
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
