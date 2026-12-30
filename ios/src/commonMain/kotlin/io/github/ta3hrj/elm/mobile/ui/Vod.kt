package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.ta3hrj.elm.core.Episode
import io.github.ta3hrj.elm.core.MovieInfo
import io.github.ta3hrj.elm.core.PlaylistException
import io.github.ta3hrj.elm.core.Redact
import io.github.ta3hrj.elm.core.SeriesInfo
import io.github.ta3hrj.elm.core.VodItem
import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.core.VodOrder
import io.github.ta3hrj.elm.core.label
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.Scopes
import io.github.ta3hrj.elm.mobile.Watching
import io.github.ta3hrj.elm.mobile.episodeMark
import io.github.ta3hrj.elm.mobile.json
import io.github.ta3hrj.elm.mobile.setLists
import kotlinx.serialization.builtins.serializer

private const val ALL = "#all"
private const val BEGUN = "#begun"
private const val KEPT = "#kept"

/** Keeps the open film while it is watched. */
internal val VodItemSaver = Saver<VodItem?, String>(
    save = { item -> item?.let { json.encodeToString(VodItem.serializer(), it) }.orEmpty() },
    restore = { text -> if (text.isEmpty()) null else json.decodeFromString(VodItem.serializer(), text) },
)

/** Films and series by category. */
@Composable
fun VodScreen(model: AppModel) {
    var kind by rememberSaveable { mutableStateOf(VodKind.MOVIE) }
    val places = rememberSaveableStateHolder()
    LaunchedEffect(kind, model.playlist?.id) { model.loadVod(kind) }
    places.SaveableStateProvider("${model.playlist?.id} $kind") {
        VodPlaces(model, kind) {
            for ((k, label) in listOf(VodKind.MOVIE to tx("Filmler", "Films"), VodKind.SERIES to tx("Diziler", "Series"))) {
                FilterChip(kind == k, { kind = k }, label = { Text(label) }, modifier = Modifier.padding(end = 8.dp))
            }
        }
    }
}

@Composable
private fun VodPlaces(model: AppModel, kind: VodKind, chips: @Composable () -> Unit) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<String?>(null) }
    var sorting by remember { mutableStateOf(false) }
    var item by rememberSaveable(stateSaver = VodItemSaver) { mutableStateOf<VodItem?>(null) }
    val places = rememberSaveableStateHolder()
    item?.let { return VodDetail(model, it) { item = null } }
    val index = model.vod[kind]
    // Keeps the place in the lists while a film's own screen is open.
    places.SaveableStateProvider(open ?: "categories") {
        Column(Modifier.fillMaxSize()) {
            val group = when (val key = open) {
                null -> null
                ALL -> tx("Tümü", "All") to index?.all
                BEGUN -> tx("İzlemeye devam et", "Continue watching") to model.begun(kind).map { it.item }
                KEPT -> tx("Sonra izle", "Watch later") to model.kept(kind)
                else -> key to index?.groups?.firstOrNull { it.name == key && !it.locked }?.items
            }
            if (group != null) {
                ScreenTitle(group.first, { open = null }) {
                    if (open != BEGUN && open != KEPT) IconButton(onClick = { sorting = true }) { Icon(Icons.Filled.SwapVert, contentDescription = tx("Sırala", "Sort")) }
                }
                VodGrid(model, group.second.orEmpty()) { item = it }
                return@Column
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { chips() }
            val problem = model.vodProblem[kind]
            when {
                problem != null -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(problem, color = Muted, textAlign = TextAlign.Center)
                    TextButton(onClick = { model.loadVod(kind, refresh = true) }) { Text(tx("Yeniden dene", "Try again")) }
                }
                index == null -> Loading()
                index.groups.isEmpty() -> EmptyNote(if (kind == VodKind.MOVIE) tx("Bu listede film yok.", "This playlist has no films.") else tx("Bu listede dizi yok.", "This playlist has no series."))
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    val begun = model.begun(kind).size
                    val kept = model.kept(kind).size
                    if (begun > 0) item { CategoryRow(tx("İzlemeye devam et", "Continue watching"), begun) { open = BEGUN } }
                    if (kept > 0) item { CategoryRow(tx("Sonra izle", "Watch later"), kept) { open = KEPT } }
                    item { CategoryRow(tx("Tümü", "All"), index.all.size) { open = ALL } }
                    items(index.groups, key = { it.name }) { g -> GroupRow(model, g, { menu = g.name }) { open = g.name } }
                }
            }
        }
    }
    if (sorting) VodOrderDialog(model) { sorting = false }
    menu?.let { GroupMenu(model, Scopes.of(kind), it) { menu = null } }
}

@Composable
fun VodOrderDialog(model: AppModel, onClose: () -> Unit) =
    ChoiceDialog(tx("Film ve dizi sırası", "Order of films and series"), VodOrder.entries.map { it to it.label() }, model.data.settings.vodOrder, onClose) { order -> model.setLists { it.copy(vodOrder = order) } }

@Composable
private fun Loading() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

@Composable
fun VodGrid(model: AppModel, items: List<VodItem>, onOpen: (VodItem) -> Unit) {
    if (items.isEmpty()) return EmptyNote(tx("Burada bir şey yok.", "Nothing here."))
    LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
        items(items, key = { it.kind.name + it.providerId }) { item ->
            Column(Modifier.clickable { onOpen(item) }.padding(6.dp)) {
                Box {
                    Poster(item.poster, item.name)
                    val begun = if (item.kind == VodKind.MOVIE) model.progressOf(item, null) else null
                    if (begun != null && begun.duration > 0) {
                        LinearProgressIndicator({ begun.position.toFloat() / begun.duration }, Modifier.fillMaxWidth().align(Alignment.BottomCenter))
                    }
                }
                Text(item.name, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun Poster(url: String?, name: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(MaterialTheme.shapes.small).background(Panel), contentAlignment = Alignment.Center) {
        Text(initials(name), color = Muted, style = MaterialTheme.typography.titleLarge)
        url?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

/** A film's or series' own screen: what it is about, and playing it. */
@Composable
fun VodDetail(model: AppModel, item: VodItem, onBack: () -> Unit) {
    var movie by remember(item) { mutableStateOf<MovieInfo?>(null) }
    var series by remember(item) { mutableStateOf<SeriesInfo?>(null) }
    var problem by remember(item) { mutableStateOf<String?>(null) }
    LaunchedEffect(item) {
        try {
            if (item.kind == VodKind.MOVIE) movie = model.movieInfo(item) else series = model.seriesInfo(item)
        } catch (e: PlaylistException) {
            problem = Redact.text(e.message.orEmpty())
        }
    }
    val begun = model.begun(item.kind).firstOrNull { it.item.providerId == item.providerId }
    val episodes = series?.seasons.orEmpty()
    var season by rememberSaveable(item.providerId) { mutableStateOf<Int?>(null) }
    val shownSeason = season?.takeIf { it in episodes } ?: begun?.episode?.season?.takeIf { it in episodes } ?: episodes.keys.firstOrNull()

    fun play(episode: Episode?, fromStart: Boolean) {
        val all = episodes.values.flatten()
        val following = if (episode == null) emptyList() else all.drop(all.indexOfFirst { it.id == episode.id } + 1)
        model.watchFilm(Watching.Film(item, episode, following, movie?.tmdbId ?: series?.tmdbId), fromStart)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTitle(item.name, onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp)) {
            item {
                Row {
                    Poster(item.poster ?: movie?.poster ?: series?.poster, item.name, Modifier.width(120.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        val facts = listOfNotNull(item.year ?: movie?.releaseDate ?: series?.releaseDate, movie?.duration, (item.rating ?: movie?.rating ?: series?.rating)?.let { "★ $it" })
                        Text(facts.joinToString(" · "), color = Muted)
                        (movie?.genre ?: series?.genre)?.let { Text(it, color = Muted, style = MaterialTheme.typography.bodySmall) }
                        if (item.kind == VodKind.MOVIE || begun?.episode != null) {
                            Button(onClick = { play(begun?.episode, fromStart = false) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                Text(
                                    when {
                                        begun == null -> tx("Oynat", "Play")
                                        begun.episode != null -> tx("Devam: ", "Continue: ") + episodeMark(begun.episode)
                                        else -> tx("Devam: ", "Continue: ") + length(begun.position)
                                    },
                                    maxLines = 1,
                                )
                            }
                        }
                        if (begun != null) {
                            OutlinedButton(onClick = { play(begun.episode, fromStart = true) }, modifier = Modifier.fillMaxWidth()) { Text(tx("Baştan oynat", "From the start"), maxLines = 1) }
                            TextButton(onClick = { model.forgetProgress(begun) }) { Text(tx("Devam listesinden çıkar", "Remove from continue"), style = MaterialTheme.typography.bodySmall) }
                        }
                        val kept = model.isKept(item)
                        TextButton(onClick = { model.toggleKept(item) }) {
                            Icon(if (kept) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, contentDescription = null)
                            Text(if (kept) tx("Sonra izle'de", "In watch later") else tx("Sonra izle", "Watch later"), maxLines = 1)
                        }
                    }
                }
            }
            (movie?.plot ?: series?.plot)?.let { plot -> item { Text(plot, modifier = Modifier.padding(top = 12.dp)) } }
            (movie?.cast ?: series?.cast)?.let { cast -> item { Text(cast, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) } }
            if (item.kind == VodKind.SERIES) {
                when {
                    problem != null -> item { Text(problem.orEmpty(), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp)) }
                    series == null -> item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                    episodes.isEmpty() -> item { Text(tx("Bölüm bulunamadı.", "No episodes found."), color = Muted, modifier = Modifier.padding(top = 12.dp)) }
                }
                if (episodes.size > 1) {
                    item {
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp)) {
                            for (s in episodes.keys) FilterChip(s == shownSeason, { season = s }, label = { Text(tx("$s. sezon", "Season $s")) }, modifier = Modifier.padding(end = 8.dp))
                        }
                    }
                }
                items(episodes[shownSeason].orEmpty(), key = { it.id }) { e -> EpisodeRow(e, playing = e.id == begun?.episode?.id) { play(e, fromStart = false) } }
            }
            item { Spacer(Modifier.padding(12.dp)) }
        }
    }
}

@Composable
fun EpisodeRow(e: Episode, playing: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${e.number}", color = if (playing) Accent else Muted, modifier = Modifier.width(36.dp))
        Column(Modifier.weight(1f)) {
            Text(e.title.ifBlank { episodeMark(e) }, maxLines = 2, overflow = TextOverflow.Ellipsis, color = if (playing) Accent else TextPrimary)
            e.duration?.let { Text(it, color = Muted, style = MaterialTheme.typography.bodySmall) }
        }
        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Muted)
    }
}

/** "1:02:03" or "2:03" */
fun length(ms: Long): String {
    val s = ms / 1000
    fun two(n: Long) = n.toString().padStart(2, '0')
    return if (s >= 3600) "${s / 3600}:${two(s / 60 % 60)}:${two(s % 60)}" else "${s / 60}:${two(s % 60)}"
}
