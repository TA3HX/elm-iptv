package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CalendarViewDay
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.label
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.Group
import io.github.ta3hrj.elm.mobile.Scopes
import io.github.ta3hrj.elm.mobile.askPin
import io.github.ta3hrj.elm.mobile.channelsOf
import io.github.ta3hrj.elm.mobile.deleteList
import io.github.ta3hrj.elm.mobile.hasArchive
import io.github.ta3hrj.elm.mobile.newList
import io.github.ta3hrj.elm.mobile.ownLists
import io.github.ta3hrj.elm.mobile.renameList

@Composable
fun ScreenTitle(text: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = if (onBack == null) 16.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tx("Geri", "Back")) }
        Text(text, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        actions()
    }
}

private const val ALL = "#all"
private const val RECENT = "#recent"
private const val ARCHIVE = "#archive"

/** The categories; tapping one opens its channels. */
@Composable
fun ChannelsScreen(model: AppModel) {
    val index = model.index
    // The category stays open while a channel is watched.
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf<String?>(null) }
    val categories = rememberLazyListState()
    val archive = remember(index) { index.all.filter(::hasArchive) }
    val group = when (val key = open) {
        null -> null
        ALL -> tx("Tüm kanallar", "All channels") to index.all
        RECENT -> tx("Son izlenenler", "Recently watched") to model.recent()
        ARCHIVE -> tx("Arşivi olanlar", "With an archive") to archive
        else -> index.groups.firstOrNull { it.name == key && !it.locked }?.let { it.name to it.items }
    }
    if (grid && index.all.isNotEmpty()) return GuideGrid(model, group?.first ?: tx("Yayın akışı", "TV guide"), group?.second ?: index.all) { grid = false }
    val gridButton = @Composable {
        if (model.guide.linkedChannels > 0) IconButton(onClick = { grid = true }) { Icon(Icons.Filled.CalendarViewDay, contentDescription = tx("Akış çizelgesi", "Guide grid")) }
    }
    Column(Modifier.fillMaxSize()) {
        if (group != null) {
            ScreenTitle(group.first, { open = null }, gridButton)
            ChannelList(model, group.second)
            return@Column
        }
        ScreenTitle(model.playlist?.name.orEmpty()) {
            gridButton()
            ProfileButton(model)
        }
        if (index.groups.isEmpty()) {
            if (model.busy == null) {
                EmptyNote(tx("Bu listede kanal yok. Ayarlar'dan listeyi yenileyebilirsiniz.", "No channels in this playlist. You can refresh it in Settings."))
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), state = categories) {
            item { CategoryRow(tx("Tüm kanallar", "All channels"), index.all.size) { open = ALL } }
            val recent = model.recent()
            if (recent.isNotEmpty()) item { CategoryRow(tx("Son izlenenler", "Recently watched"), recent.size) { open = RECENT } }
            if (archive.isNotEmpty()) item { CategoryRow(tx("Arşivi olanlar", "With an archive"), archive.size) { open = ARCHIVE } }
            items(index.groups, key = { it.name }) { g -> GroupRow(model, g, { menu = g.name }) { open = g.name } }
        }
    }
    menu?.let { GroupMenu(model, Scopes.LIVE, it) { menu = null } }
}

/** A category of the playlist: a locked one asks for the PIN, a long touch opens its menu. */
@Composable
fun GroupRow(model: AppModel, group: Group<*>, onMenu: () -> Unit, onOpen: () -> Unit) =
    CategoryRow(group.name, group.items.size.takeUnless { group.locked }, onLong = onMenu.takeUnless { model.profile.kids }) { if (group.locked) model.askPin(onOpen) else onOpen() }

/** [count] null: locked. */
@Composable
fun CategoryRow(name: String, count: Int?, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = tx("Seçenekler", "Options").takeIf { onLong != null }, onLongClick = onLong, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (count == null) Icon(Icons.Filled.Lock, contentDescription = tx("Kilitli", "Locked"), tint = Muted, modifier = Modifier.size(18.dp))
        else Text(count.toString(), color = Muted, style = MaterialTheme.typography.bodyMedium)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Muted)
    }
}

/** The favorites and the user's own lists. */
@Composable
fun FavoritesScreen(model: AppModel) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val lists = model.ownLists()
    val list = lists.firstOrNull { it.name == chosen }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(list?.name ?: tx("Favoriler", "Favorites")) {
            if (list != null) IconButton(onClick = { menu = true }) { Icon(Icons.Filled.Edit, contentDescription = tx("Listeyi düzenle", "Edit the list")) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            FilterChip(list == null, { chosen = null }, label = { Text(tx("Favoriler", "Favorites")) }, modifier = Modifier.padding(end = 8.dp))
            for (l in lists) FilterChip(l.name == list?.name, { chosen = l.name }, label = { Text(l.name) }, modifier = Modifier.padding(end = 8.dp))
            FilterChip(false, { adding = true }, label = { Text(tx("+ Yeni liste", "+ New list")) })
        }
        val channels = if (list == null) model.favorites() else model.channelsOf(list)
        when {
            channels.isNotEmpty() -> ChannelList(model, channels, place = ListPlace(list?.name))
            list == null -> EmptyNote(tx("Henüz favori yok. Bir kanalın yıldızına dokunun.", "No favorites yet. Tap a channel's star."))
            else -> EmptyNote(tx("Bu liste boş. Bir kanala uzun dokunup \"Kendi listeme ekle\" deyin.", "This list is empty. Touch and hold a channel and choose \"Add to my own list\"."))
        }
    }
    if (adding) {
        TextDialog(tx("Yeni liste", "New list"), tx("Ad", "Name"), tx("Ekle", "Add"), onClose = { adding = false }) {
            model.newList(it)
            chosen = it.trim()
        }
    }
    if (list == null) return
    if (menu) {
        MenuDialog(list.name, listOf(Entry(tx("Adını değiştir", "Rename")) { renaming = true }, Entry(tx("Listeyi sil", "Delete the list")) { model.deleteList(list.name) })) { menu = false }
    }
    if (renaming) {
        TextDialog(tx("Listenin adı", "The list's name"), tx("Ad", "Name"), tx("Kaydet", "Save"), list.name, { renaming = false }) {
            if (model.renameList(list.name, it)) chosen = it.trim()
        }
    }
}

@Composable
fun ChannelList(model: AppModel, channels: List<Channel>, state: LazyListState = rememberLazyListState(), playing: String? = null, place: ListPlace? = null) {
    val now = rememberNow(model)
    var menu by remember { mutableStateOf<Channel?>(null) }
    LazyColumn(Modifier.fillMaxSize(), state = state) {
        items(channels, key = { it.streamUrl }) { channel ->
            ChannelRow(model, channel, now, playing = channel.streamUrl == playing, onMenu = { menu = channel }) { model.watch(channel, channels) }
        }
    }
    menu?.let { ChannelMenu(model, it, place) { menu = null } }
}

@Composable
private fun ChannelRow(model: AppModel, channel: Channel, now: Long, playing: Boolean, onMenu: () -> Unit, onClick: () -> Unit) {
    val favorite = model.isFavorite(channel)
    Row(
        Modifier.fillMaxWidth().background(if (playing) Accent.copy(alpha = 0.18f) else Color.Transparent)
            .combinedClickable(onLongClickLabel = tx("Seçenekler", "Options"), onLongClick = onMenu, onClick = onClick)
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
        channel.number?.let { Text(it.toString(), color = Muted, style = MaterialTheme.typography.bodySmall) }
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
