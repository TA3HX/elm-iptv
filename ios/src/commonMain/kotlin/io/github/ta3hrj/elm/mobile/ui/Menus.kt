package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.EpgProgramme
import io.github.ta3hrj.elm.core.SearchText
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.addToList
import io.github.ta3hrj.elm.mobile.addToMulti
import io.github.ta3hrj.elm.mobile.askPin
import io.github.ta3hrj.elm.mobile.flagOf
import io.github.ta3hrj.elm.mobile.guideLinkOf
import io.github.ta3hrj.elm.mobile.hasPin
import io.github.ta3hrj.elm.mobile.hideChannel
import io.github.ta3hrj.elm.mobile.move
import io.github.ta3hrj.elm.mobile.ownLists
import io.github.ta3hrj.elm.mobile.reminderOf
import io.github.ta3hrj.elm.mobile.removeFromList
import io.github.ta3hrj.elm.mobile.setGroup
import io.github.ta3hrj.elm.mobile.setGuideLink
import io.github.ta3hrj.elm.mobile.toggleReminder
import kotlinx.serialization.json.add

/** The list a channel is seen in, when its order is the user's own; [name] null means the favorites. */
class ListPlace(val name: String?)

private enum class Step { MENU, LISTS, NEW_LIST, GUIDE }

/** What a long touch on a channel offers. */
@Composable
fun ChannelMenu(model: AppModel, channel: Channel, place: ListPlace?, onClose: () -> Unit) {
    var step by remember { mutableStateOf(Step.MENU) }
    when (step) {
        Step.MENU -> MenuDialog(channel.name, buildList {
            add(Entry(if (model.isFavorite(channel)) tx("Favorilerden çıkar", "Remove from favorites") else tx("Favorilere ekle", "Add to favorites")) { model.toggleFavorite(channel) })
            add(Entry(tx("Kendi listeme ekle…", "Add to my own list…"), stays = true) { step = Step.LISTS })
            if (place != null) {
                add(Entry(tx("Yukarı taşı", "Move up"), stays = true) { model.move(place.name, channel, -1) })
                add(Entry(tx("Aşağı taşı", "Move down"), stays = true) { model.move(place.name, channel, +1) })
                place.name?.let { list -> add(Entry(tx("Bu listeden çıkar", "Remove from this list")) { model.removeFromList(list, channel) }) }
            }
            add(Entry(tx("Çoklu ekranda izle", "Watch side by side")) { model.addToMulti(channel) })
            if (model.playlist?.isCameras != true) add(Entry(tx("Yayın akışını eşleştir…", "Match the guide…"), stays = true) { step = Step.GUIDE })
            if (!model.profile.kids) add(Entry(tx("Kanalı gizle", "Hide the channel")) { model.hideChannel(channel) })
        }, onClose)
        Step.LISTS -> MenuDialog(
            tx("Kendi listelerim", "My own lists"),
            model.ownLists().map { list -> Entry(list.name) { model.addToList(list.name, channel) } } + Entry(tx("Yeni liste…", "New list…"), stays = true) { step = Step.NEW_LIST },
            onClose,
        )
        Step.NEW_LIST -> TextDialog(tx("Yeni liste", "New list"), tx("Ad", "Name"), tx("Ekle", "Add"), onClose = onClose) { model.addToList(it, channel) }
        Step.GUIDE -> GuideMatch(model, channel, onClose)
    }
}

/** What a long touch on a category offers; its name is kept in the playlist's flags. */
@Composable
fun GroupMenu(model: AppModel, scope: String, name: String, onClose: () -> Unit) {
    val locked = model.flagOf(scope, name)?.locked == true
    MenuDialog(name, buildList {
        add(Entry(tx("Kategoriyi gizle", "Hide the category")) { model.setGroup(scope, name, hidden = true) })
        if (model.hasPin) {
            add(Entry(if (locked) tx("Kilidi kaldır", "Remove the lock") else tx("PIN ile kilitle", "Lock with the PIN")) { model.askPin { model.setGroup(scope, name, locked = !locked) } })
        } else {
            add(Entry(tx("Kilitlemek için Ayarlar'da PIN belirleyin", "Set a PIN in Settings to lock it")) {})
        }
    }, onClose)
}

/** Chooses the guide channel of [channel] by hand. */
@Composable
private fun GuideMatch(model: AppModel, channel: Channel, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val sources = remember(model.guideSources) { model.guideSources.map { (id, name) -> Triple(id, name, SearchText.normalize("$name $id")) }.sortedBy { it.third } }
    val chosen = model.guideLinkOf(channel)
    val words = SearchText.normalize(query).trim().split(' ')
    val found = sources.filter { s -> words.all { it in s.third } }.take(200)
    fun choose(id: String?) {
        onClose()
        model.setGuideLink(channel, id)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tx("Yayın akışı: ", "Guide: ") + channel.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                Field(query, { query = it }, tx("Rehber kanalı ara", "Search the guide's channels"), KeyboardType.Text)
                if (sources.isEmpty()) Text(tx("Bu listenin rehberi okunmadı.", "This playlist's guide has not been read."), color = Muted)
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    item { Choice(tx("Otomatik", "Automatic"), chosen == null) { choose(null) } }
                    item { Choice(tx("Akış yok", "No guide"), chosen == "") { choose("") } }
                    items(found, key = { it.first }) { (id, name) -> Choice(name, chosen == id) { choose(id) } }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tx("Kapat", "Close")) } },
    )
}

/** A programme's text and what can be done with it. */
@Composable
fun ProgrammeDialog(model: AppModel, channel: Channel, p: EpgProgramme, onClose: () -> Unit) {
    val now = rememberNow(model)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(p.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("${channel.name} · ${day(p.start, now)} ${clock(p.start)}–${clock(p.stop)}", color = Accent)
                p.description?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            Row {
                if (p.start > now) {
                    val on = model.reminderOf(channel, p) != null
                    TextButton(onClick = {
                        onClose()
                        model.toggleReminder(channel, p)
                    }) { Text(if (on) tx("Hatırlatmayı kaldır", "Remove the reminder") else tx("Hatırlat", "Remind me")) }
                }
                if (p.start <= now && now < p.stop) {
                    TextButton(onClick = {
                        onClose()
                        model.watch(channel, listOf(channel))
                    }) { Text(tx("Canlı izle", "Watch live")) }
                }
                if (model.canReplay(channel, p)) {
                    TextButton(onClick = {
                        onClose()
                        model.watchArchive(channel, p)
                    }) { Text(tx("Baştan izle", "From the start")) }
                }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tx("Kapat", "Close")) } },
    )
}
