package io.github.ta3hrj.elm.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener

/**
 * A button whose menu opens above it in a small window of its own. A normal drop-down is drawn inside the
 * app's window and ends up behind the video. Closes on a click elsewhere, Esc, or `close()`.
 */
@Composable
fun PlayerMenuButton(icon: ImageVector, label: String, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var closedAt by remember { mutableStateOf(0L) }
    var anchor by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current.density
    fun close() {
        open = false
        closedAt = System.currentTimeMillis()
    }
    Box(Modifier.onGloballyPositioned { anchor = it.positionOnScreen() }) {
        // The click on the button that takes the focus from the open menu has closed it already.
        IconButton(onClick = { if (System.currentTimeMillis() - closedAt > 200) open = true }) { Icon(icon, label) }
    }
    if (!open) return
    val x = (anchor.x / density).toInt()
    val bottom = (anchor.y / density).toInt()
    DialogWindow(
        onCloseRequest = ::close,
        state = rememberDialogState(position = WindowPosition(x.dp, bottom.dp), size = DpSize(MENU_WIDTH.dp, Dp.Unspecified)),
        title = label,
        undecorated = true,
        resizable = false,
        onPreviewKeyEvent = { if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) { close(); true } else false },
    ) {
        DisposableEffect(Unit) {
            // The height is only known once the entries are laid out.
            fun place() {
                val screen = window.graphicsConfiguration.bounds
                window.setLocation(
                    x.coerceAtMost(screen.x + screen.width - window.width).coerceAtLeast(screen.x),
                    (bottom - window.height).coerceAtLeast(screen.y),
                )
            }
            val resized = object : ComponentAdapter() {
                override fun componentResized(e: ComponentEvent) = place()
            }
            val focus = object : WindowFocusListener {
                override fun windowGainedFocus(e: WindowEvent) = Unit
                override fun windowLostFocus(e: WindowEvent) = close()
            }
            place()
            window.addComponentListener(resized)
            window.addWindowFocusListener(focus)
            onDispose {
                window.removeComponentListener(resized)
                window.removeWindowFocusListener(focus)
            }
        }
        ElmTheme {
            Surface(border = BorderStroke(1.dp, Muted.copy(alpha = 0.4f))) {
                Column(Modifier.width(MENU_WIDTH.dp).heightIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) { content(::close) }
            }
        }
    }
}

private const val MENU_WIDTH = 360
