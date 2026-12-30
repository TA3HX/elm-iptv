package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.EpgProgramme
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.reminderOf

private const val HALF_HOUR = 30 * 60_000L
private const val HOURS = 26
private const val DP_PER_MINUTE = 3
private val NAMES = 104.dp

/** The programmes of many channels side by side on one time line, from two hours ago to a day ahead. */
@Composable
fun GuideGrid(model: AppModel, title: String, channels: List<Channel>, onBack: () -> Unit) {
    val now = rememberNow(model)
    val start = remember(now / HALF_HOUR) { (now - 4 * HALF_HOUR) / HALF_HOUR * HALF_HOUR }
    val time = rememberScrollState()
    val density = LocalDensity.current
    var chosen by remember { mutableStateOf<Pair<Channel, EpgProgramme>?>(null) }
    LaunchedEffect(start) { time.scrollTo(with(density) { (((now - start) / 60_000 - 15) * DP_PER_MINUTE).toInt().dp.roundToPx() }) }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(title, onBack)
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.width(NAMES))
            Row(Modifier.weight(1f).horizontalScroll(time, enabled = false)) {
                for (i in 0 until HOURS * 2) Text(clock(start + i * HALF_HOUR), color = Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width((30 * DP_PER_MINUTE).dp).padding(start = 4.dp))
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(channels, key = { it.streamUrl }) { channel ->
                Row(Modifier.fillMaxWidth().height(56.dp).padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        channel.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.width(NAMES).clickable { model.watch(channel, channels) }.padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                    Box(Modifier.weight(1f).horizontalScroll(time)) { Lane(model, channel, start, now, time) { chosen = channel to it } }
                }
            }
        }
    }
    chosen?.let { (channel, p) -> ProgrammeDialog(model, channel, p) { chosen = null } }
}

@Composable
private fun Lane(model: AppModel, channel: Channel, start: Long, now: Long, scroll: ScrollState, onOpen: (EpgProgramme) -> Unit) {
    val end = start + HOURS * 2 * HALF_HOUR
    fun at(t: Long) = ((t.coerceIn(start, end) - start) / 60_000 * DP_PER_MINUTE).toInt().dp
    Box(Modifier.width(at(end)).fillMaxHeight()) {
        val programmes = remember(model.guide, channel.streamUrl, start) { model.guide.programmes(channel.streamUrl).filter { it.stop > start && it.start < end } }
        for (p in programmes) {
            val width = at(p.stop) - at(p.start) - 2.dp
            if (width <= 0.dp) continue
            val onAir = p.start <= now && now < p.stop
            val from = at(p.start)
            Column(
                Modifier.offset(x = from).width(width).fillMaxHeight().clip(MaterialTheme.shapes.small)
                    .background(if (onAir) Color(0xFF1F3550) else Panel).clickable { onOpen(p) }.padding(horizontal = 6.dp, vertical = 5.dp)
                    // The text stays in view while the beginning of a long programme is scrolled away.
                    .offset { IntOffset((scroll.value - from.roundToPx()).coerceIn(0, (width - 60.dp).coerceAtLeast(0.dp).roundToPx()), 0) },
            ) {
                Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = if (p.stop <= now && !model.canReplay(channel, p)) Muted else TextPrimary)
                val mark = if (model.reminderOf(channel, p) != null) "⏰ " else ""
                Text(mark + clock(p.start), maxLines = 1, color = Muted, style = MaterialTheme.typography.labelSmall)
            }
        }
        Box(Modifier.offset(x = at(now)).width(2.dp).fillMaxHeight().background(Accent))
    }
}
