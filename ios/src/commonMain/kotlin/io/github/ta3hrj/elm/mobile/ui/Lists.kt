package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel

@Composable
fun ScreenTitle(text: String, onBack: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = if (onBack == null) 16.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tx("Geri", "Back")) }
        Text(text, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private const val ALL = "#all"
private const val RECENT = "#recent"

/** The categories; tapping one opens its channels. */
@Composable
fun ChannelsScreen(model: AppModel) {
    val index = model.index
    // The category stays open while a channel is watched.
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val categories = rememberLazyListState()
    val group = when (val key = open) {
        null -> null
        ALL -> tx("Tüm kanallar", "All channels") to index.all
        RECENT -> tx("Son izlenenler", "Recently watched") to model.recent()
        else -> index.groups.firstOrNull { it.name == key }?.let { it.name to it.items }
    }
    Column(Modifier.fillMaxSize()) {
        if (group != null) {
            ScreenTitle(group.first) { open = null }
            ChannelList(model, group.second)
            return@Column
        }
        ScreenTitle(model.playlist?.name.orEmpty())
        if (index.all.isEmpty()) {
            if (model.busy == null) {
                EmptyNote(tx("Bu listede kanal yok. Ayarlar'dan listeyi yenileyebilirsiniz.", "No channels in this playlist. You can refresh it in Settings."))
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), state = categories) {
            item { CategoryRow(tx("Tüm kanallar", "All channels"), index.all.size) { open = ALL } }
            val recent = model.recent()
            if (recent.isNotEmpty()) item { CategoryRow(tx("Son izlenenler", "Recently watched"), recent.size) { open = RECENT } }
            items(index.groups, key = { it.name }) { g -> CategoryRow(g.name, g.items.size) { open = g.name } }
        }
    }
}

@Composable
fun CategoryRow(name: String, count: Int, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(count.toString(), color = Muted, style = MaterialTheme.typography.bodyMedium)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Muted)
    }
}

@Composable
fun FavoritesScreen(model: AppModel) {
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tx("Favoriler", "Favorites"))
        val favorites = model.favorites()
        if (favorites.isEmpty()) EmptyNote(tx("Henüz favori yok. Bir kanalın yıldızına dokunun.", "No favorites yet. Tap a channel's star."))
        else ChannelList(model, favorites)
    }
}

@Composable
fun ChannelList(model: AppModel, channels: List<Channel>, state: LazyListState = rememberLazyListState(), playing: String? = null) {
    val now = rememberNow(model)
    LazyColumn(Modifier.fillMaxSize(), state = state) {
        items(channels, key = { it.streamUrl }) { channel ->
            ChannelRow(model, channel, now, playing = channel.streamUrl == playing) { model.watch(channel, channels) }
        }
    }
}

@Composable
private fun ChannelRow(model: AppModel, channel: Channel, now: Long, playing: Boolean, onClick: () -> Unit) {
    val favorite = model.isFavorite(channel)
    Row(
        Modifier.fillMaxWidth().background(if (playing) Accent.copy(alpha = 0.18f) else Color.Transparent).clickable(onClick = onClick)
            .heightIn(min = 60.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Logo(channel)
        Spacer(Modifier.width(12.dp))
        val programme = model.guide.now(channel.streamUrl, now)
        Column(Modifier.weight(1f)) {
            Text(channel.name, maxLines = if (programme == null) 2 else 1, overflow = TextOverflow.Ellipsis, color = if (playing) Accent else TextPrimary)
            if (programme != null) {
                Text("${clock(programme.start)} ${programme.title}", maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        IconButton(onClick = { model.toggleFavorite(channel) }) {
            Icon(
                if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = if (favorite) tx("Favorilerden çıkar", "Remove from favorites") else tx("Favorilere ekle", "Add to favorites"),
                tint = if (favorite) Gold else Muted,
            )
        }
    }
}

/** The channel's logo, with its initials when there is none or it does not load. */
@Composable
private fun Logo(channel: Channel) {
    Box(Modifier.size(width = 60.dp, height = 40.dp).background(Panel, MaterialTheme.shapes.small), contentAlignment = Alignment.Center) {
        var loaded by remember(channel.logo) { mutableStateOf(false) }
        if (!loaded) Text(initials(channel.name), style = MaterialTheme.typography.labelMedium, color = Muted)
        channel.logo?.let { AsyncImage(model = it, contentDescription = null, onSuccess = { loaded = true }, modifier = Modifier.fillMaxSize().padding(3.dp)) }
    }
}

internal fun initials(name: String): String =
    name.split(' ', '-', '_', '|', ':').filter { it.isNotBlank() && it[0].isLetterOrDigit() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
