package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.MultiView
import io.github.ta3hrj.elm.core.Pane
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.Playback
import io.github.ta3hrj.elm.mobile.Playback.State
import io.github.ta3hrj.elm.mobile.addToMulti
import io.github.ta3hrj.elm.mobile.closeMulti
import io.github.ta3hrj.elm.mobile.closePane
import io.github.ta3hrj.elm.mobile.listenTo

/** Up to four channels at once; the one touched last is heard. */
@Composable
fun MultiScreen(model: AppModel, view: MultiView) {
    var picking by remember { mutableStateOf(false) }
    if (picking) {
        Box(Modifier.fillMaxSize().brandGlow().windowInsetsPadding(WindowInsets.safeDrawing)) {
            ChannelPicker(model, onBack = { picking = false }) {
                picking = false
                model.addToMulti(it)
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
        val columns = if (maxWidth > maxHeight) MultiView.columns(view.panes.size) else 1
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { model.closeMulti() }) { Text(tx("Kapat", "Close")) }
                Text(tx("Sesi duymak için pencereye dokunun", "Touch a window to hear it"), color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                TextButton(enabled = !view.full, onClick = { picking = true }) { Text(tx("Kanal ekle", "Add a channel")) }
            }
            for (row in view.panes.chunked(columns)) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    for (pane in row) key(pane.id) { PaneView(model, view, pane, Modifier.weight(1f).fillMaxHeight()) }
                    if (row.size < columns) Box(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PaneView(model: AppModel, view: MultiView, pane: Pane, modifier: Modifier) {
    val player = model.players[pane.id] ?: return
    val heard = view.panes.getOrNull(view.audible)?.id == pane.id
    val name = pane.channel?.name.orEmpty()
    Box(modifier.padding(2.dp).border(2.dp, if (heard) Accent else Color.Transparent).padding(2.dp)) {
        player.engine.Surface(Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().semantics { contentDescription = name }.clickable(remember { MutableInteractionSource() }, indication = null) { model.listenTo(pane.id) })
        when (player.playback.state) {
            Playback.State.PLAYING -> Unit
            Playback.State.FAILED -> TextButton(onClick = { player.playback.togglePause() }, modifier = Modifier.align(Alignment.Center)) { Text(tx("Açılamadı. Yeniden dene", "Did not open. Try again")) }
            else -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(32.dp))
        }
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = if (heard) Accent else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(start = 8.dp))
            IconButton(onClick = { model.closePane(pane.id) }) { Icon(Icons.Filled.Close, contentDescription = tx("Pencereyi kapat", "Close this window"), tint = Color.White) }
        }
    }
}

@Composable
private fun ChannelPicker(model: AppModel, onBack: () -> Unit, onPick: (Channel) -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = remember(query, model.index) { if (query.isBlank()) model.index.all else model.index.search(query) }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tx("Kanal ekle", "Add a channel"), onBack)
        Box(Modifier.padding(horizontal = 16.dp)) { Field(query, { query = it }, tx("Kanal ara", "Search channels"), KeyboardType.Text) }
        LazyColumn(Modifier.fillMaxSize()) {
            items(shown, key = { it.streamUrl }) { channel ->
                Text(channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().clickable { onPick(channel) }.padding(horizontal = 16.dp, vertical = 14.dp))
            }
        }
    }
}
