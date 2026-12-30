package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.EpgProgramme
import io.github.ta3hrj.elm.core.VodItem
import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import kotlinx.coroutines.delay

private enum class Place { CHANNELS, PROGRAMMES, FILMS, SERIES }

/** What was found, of the kind that was searched. */
private class Found(val channels: List<Channel>? = null, val programmes: List<Pair<Channel, EpgProgramme>>? = null, val vod: List<VodItem>? = null) {
    val isEmpty get() = channels.isNullOrEmpty() && programmes.isNullOrEmpty() && vod.isNullOrEmpty()
}

@Composable
fun SearchScreen(model: AppModel) {
    var query by rememberSaveable { mutableStateOf("") }
    var place by rememberSaveable { mutableStateOf(Place.CHANNELS) }
    var open by rememberSaveable(stateSaver = VodItemSaver) { mutableStateOf<VodItem?>(null) }
    var found by remember { mutableStateOf<Found?>(null) }
    val kind = when (place) { Place.FILMS -> VodKind.MOVIE; Place.SERIES -> VodKind.SERIES; else -> null }
    LaunchedEffect(kind, model.playlist?.id) { kind?.let { model.loadVod(it) } }
    LaunchedEffect(query, place, model.index, model.guide, kind?.let { model.vod[it] }) {
        // Waits for a pause in typing: a list can have tens of thousands of entries.
        if (query.isNotBlank()) delay(150)
        found = when {
            query.isBlank() -> null
            kind != null -> model.vod[kind]?.let { model.search { _ -> Found(vod = it.search(query)) } }
            place == Place.CHANNELS -> model.index.let { index -> model.search { _ -> Found(channels = index.search(query)) } }
            else -> {
                val index = model.index
                val guide = model.guide
                model.search { check ->
                    val hits = guide.search(index.all.map { it.streamUrl }, query, model.now(), check = check)
                    Found(programmes = index.find(hits.map { it.first }).zip(hits) { channel, hit -> channel to hit.second })
                }
            }
        }
    }
    open?.let { return VodDetail(model, it) { open = null } }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tx("Ara", "Search"))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text(tx("Ad yazın", "Type a name")) },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = tx("Temizle", "Clear")) } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        if (model.playlist?.isCameras != true) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                for (p in Place.entries) FilterChip(place == p, { place = p }, label = { Text(p.label) }, modifier = Modifier.padding(end = 8.dp))
            }
        }
        val result = found
        when {
            kind != null && model.vodProblem[kind] != null -> EmptyNote(model.vodProblem.getValue(kind))
            query.isBlank() -> EmptyNote(tx("${model.index.all.size} kanal ve listenin film, dizi ve programları içinde arayın.", "Search ${model.index.all.size} channels and the playlist's films, series and programmes."))
            result == null -> EmptyNote(tx("Aranıyor…", "Searching…"))
            result.isEmpty -> EmptyNote(tx("\"$query\" bulunamadı.", "Nothing found for \"$query\"."))
            result.channels != null -> ChannelList(model, result.channels)
            result.programmes != null -> Programmes(model, result.programmes)
            else -> VodGrid(model, result.vod.orEmpty()) { open = it }
        }
    }
}

private val Place.label: String
    get() = when (this) {
        Place.CHANNELS -> tx("Kanallar", "Channels")
        Place.PROGRAMMES -> tx("Programlar", "Programmes")
        Place.FILMS -> tx("Filmler", "Films")
        Place.SERIES -> tx("Diziler", "Series")
    }

/** Programmes now and later: one on air opens its channel, a later one can be reminded of. */
@Composable
private fun Programmes(model: AppModel, found: List<Pair<Channel, EpgProgramme>>) {
    val now = rememberNow(model)
    var opened by remember { mutableStateOf<Pair<Channel, EpgProgramme>?>(null) }
    LazyColumn(Modifier.fillMaxSize()) {
        items(found) { (channel, programme) ->
            Column(Modifier.fillMaxWidth().clickable { if (programme.start <= now) model.watch(channel, listOf(channel)) else opened = channel to programme }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(programme.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${day(programme.start, now)} ${clock(programme.start)} · ${channel.name}", maxLines = 1, overflow = TextOverflow.Ellipsis, color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    opened?.let { (channel, programme) -> ProgrammeDialog(model, channel, programme) { opened = null } }
}
