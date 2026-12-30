package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.dateParts
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.AppModel.Companion.two
import kotlinx.coroutines.delay

/** The time, to half a minute. */
@Composable
fun rememberNow(model: AppModel): Long {
    val now by produceState(model.now()) {
        while (true) {
            delay(30_000)
            value = model.now()
        }
    }
    return now
}

/** "21:05" */
fun clock(time: Long): String = dateParts(time).let { "${two(it.hour)}:${two(it.minute)}" }

/** "Today", "Yesterday" or "24.12". */
fun day(time: Long, now: Long): String {
    fun date(t: Long) = dateParts(t).let { "${two(it.day)}.${two(it.month)}" }
    return when (val date = date(time)) {
        date(now) -> tx("Bugün", "Today")
        date(now - DAY_MS) -> tx("Dün", "Yesterday")
        date(now + DAY_MS) -> tx("Yarın", "Tomorrow")
        else -> date
    }
}

private const val DAY_MS = 86_400_000L

/** A channel's programmes, opened at the one on air. Past ones play from the archive where the provider keeps one. */
@Composable
fun GuideList(model: AppModel, channel: Channel, playing: Long? = null) {
    val programmes = model.guide.programmes(channel.streamUrl)
    if (programmes.isEmpty()) return EmptyNote(tx("Bu kanalın yayın akışı yok.", "There is no guide for this channel."))
    val now = rememberNow(model)
    val at = programmes.indexOfFirst { it.stop > now }.let { if (it < 0) programmes.lastIndex else it }
    LazyColumn(Modifier.fillMaxSize(), state = rememberLazyListState(maxOf(0, at - 1))) {
        items(programmes) { p ->
            val onAir = p.start <= now && now < p.stop
            val replay = model.canReplay(channel, p)
            val shown = if (playing == null) onAir else p.start == playing
            Row(
                Modifier.fillMaxWidth().background(if (shown) Accent.copy(alpha = 0.18f) else Color.Transparent)
                    .then(if (replay) Modifier.clickable { model.watchArchive(channel, p) } else Modifier)
                    .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.width(72.dp)) {
                    Text(clock(p.start), color = if (onAir) Accent else TextPrimary)
                    Text(day(p.start, now), color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                Column(Modifier.weight(1f)) {
                    Text(p.title, maxLines = 2, overflow = TextOverflow.Ellipsis, color = if (p.stop <= now && !replay) Muted else TextPrimary)
                    p.description?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Muted, style = MaterialTheme.typography.bodySmall) }
                }
                if (replay) Icon(Icons.Filled.Replay, contentDescription = tx("Arşivden izle", "Watch from the archive"), tint = Accent)
            }
        }
    }
}
