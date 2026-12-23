package com.pulsetrack.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.pulsetrack.app.domain.Category

val Ink = Color(0xFF0D0F14)
val Accent = Color(0xFF7C9CFF)
val MutedText = Color(0xFF9AA3B2)

private val palette = listOf(
    0xFFFF6FA5, 0xFFFF8A4C, 0xFFFF5C5C, 0xFF4CD4A0, 0xFF4CC3FF, 0xFFB388FF, 0xFFFFD45C, 0xFF8A93A6,
    0xFF66E0E0, 0xFFC5E063, 0xFFE08AD8, 0xFF9DB4FF,
)

fun Category.color() = Color(palette[ordinal.coerceAtLeast(0) % palette.size])

/** Simple bar chart, one bar per value. */
@Composable
fun Bars(values: List<Long>, labels: List<String>) {
    val max = values.maxOrNull()?.coerceAtLeast(1) ?: 1
    Row(Modifier.fillMaxWidth().height(140.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        values.forEachIndexed { i, value ->
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(Modifier.weight(1f).fillMaxWidth()) {
                    val h = size.height * value / max
                    drawRect(Accent, Offset(0f, size.height - h), Size(size.width, h))
                }
                Muted(labels[i])
            }
        }
    }
}

@Composable
fun PulseTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Accent, onPrimary = Ink, background = Ink, surface = Ink,
        surfaceContainer = Color(0xFF141821), onBackground = Color(0xFFF2F4F8),
        onSurface = Color(0xFFF2F4F8), onSurfaceVariant = MutedText,
    ),
    content = content,
)

/** Translucent card with a thin highlight border. Cheap: no live blur. */
@Composable
fun GlassCard(onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = Color.White.copy(alpha = 0.05f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.09f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val click = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
        Column(click.animateContentSize().padding(16.dp).fillMaxWidth(), content = content)
    }
}

@Composable
fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)

@Composable
fun Muted(text: String) = Text(text, color = MutedText, style = MaterialTheme.typography.bodySmall)

/** 270 degree arc showing screen time against an 8 hour reference. */
@Composable
fun ArcHero(value: String, caption: String, fraction: Float) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "arc")
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(210.dp)) {
            val width = 16.dp.toPx()
            val inset = Offset(width / 2, width / 2)
            val area = Size(size.width - width, size.height - width)
            val stroke = Stroke(width, cap = StrokeCap.Round)
            drawArc(Color.White.copy(alpha = 0.08f), 135f, 270f, false, inset, area, style = stroke)
            drawArc(Accent, 135f, 270f * animated, false, inset, area, style = stroke)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.displaySmall)
            Muted(caption)
        }
    }
}

@Composable
fun Donut(slices: Map<Category, Long>) {
    val total = slices.values.sum().coerceAtLeast(1).toFloat()
    Canvas(Modifier.size(120.dp).padding(10.dp)) {
        var start = -90f
        slices.forEach { (category, ms) ->
            val sweep = 360f * ms / total
            drawArc(category.color(), start, sweep, false, style = Stroke(18.dp.toPx()))
            start += sweep
        }
    }
}
