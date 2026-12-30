package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser

val Accent = Color(0xFF4FA3FF)
val Background = Color(0xFF0D131C)
val Panel = Color(0xFF172130)
val Muted = Color(0xFF97A3B6)
val TextPrimary = Color(0xFFE8ECF2)
val Gold = Color(0xFFFFC857)

@Composable
fun ElmTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Accent,
        onPrimary = Color(0xFF06121F),
        primaryContainer = Color(0xFF1C3B5E),
        onPrimaryContainer = TextPrimary,
        secondaryContainer = Color(0xFF1C3B5E),
        onSecondaryContainer = TextPrimary,
        background = Background,
        surface = Background,
        surfaceVariant = Panel,
        surfaceContainer = Panel,
        surfaceContainerHigh = Panel,
        surfaceContainerHighest = Panel,
        onBackground = TextPrimary,
        onSurface = TextPrimary,
        onSurfaceVariant = Muted,
    ),
    content = content,
)

/** The brand glow of the TV app: deep navy with a soft blue light at the top right. */
fun Modifier.brandGlow(): Modifier = drawBehind {
    drawRect(Background)
    drawRect(Brush.radialGradient(listOf(Color(0xFF173D66), Color.Transparent), Offset(size.width * 0.85f, size.height * 0.08f), size.maxDimension * 0.5f))
    drawRect(Brush.radialGradient(listOf(Color(0xFF112840), Color.Transparent), Offset(0f, size.height), size.maxDimension * 0.4f))
}

@Composable
fun Emblem(modifier: Modifier) = Canvas(modifier) { drawEmblem() }

private fun path(data: String) = PathParser().parsePathString(data).toPath()

/** The ELM emblem, from the same 512-unit drawing as the Android icon. */
fun DrawScope.drawEmblem() {
    val unit = size.minDimension / 512f
    translate((size.width - 512 * unit) / 2, (size.height - 512 * unit) / 2) {
        scale(unit, unit, Offset.Zero) {
            drawPath(
                path("M437.7,182.6 A196,196 0 1,1 329.4,74.3"),
                Brush.linearGradient(0f to Color(0xFF2F6BFF), 0.55f to Accent, 1f to Color(0xFF3EE0FF), start = Offset(70f, 450f), end = Offset(440f, 70f)),
                style = Stroke(40f, cap = StrokeCap.Round),
            )
            drawCircle(Color(0xFFFF5A6E), 24f, Offset(394.6f, 117.4f))
            drawCircle(Brush.linearGradient(listOf(Color(0xFF1E5BE0), Accent), Offset(150f, 390f), Offset(370f, 120f)), 138f, Offset(256f, 256f))
            val triangle = path("M222,196 L222,316 L322,256 Z")
            drawPath(triangle, Color.White)
            drawPath(triangle, Color.White, style = Stroke(18f, join = StrokeJoin.Round))
        }
    }
}
