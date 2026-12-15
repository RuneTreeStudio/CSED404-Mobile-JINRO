package com.mobilecomputing.manual_data_logger.ui

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.cycle.CycleOption
import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Estimate
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.cycle.LightTime
import com.mobilecomputing.manual_data_logger.cycle.NextGreen
import com.mobilecomputing.manual_data_logger.cycle.Observation
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import com.mobilecomputing.manual_data_logger.cycle.at
import com.mobilecomputing.manual_data_logger.ui.theme.ManualDataLoggerTheme
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

private val SIDE = 8.dp // so marks at the edges are whole
private val TOP = 14.dp // the "now" triangle and the next light's name
private val LABEL = 16.dp // the lengths, inside the band
private val LINE = 16.dp
private val PAD = 4.dp
private val TICKS = 6.dp
private val TAP = 16.dp

private sealed interface Selection {
    data class Of(val reading: ChartReading) : Selection
    data object Next : Selection
}

private class Palette(val red: Color, val green: Color, val surface: Color, val ink: Color)

/**
 * The cycle of [forecast]'s pattern, with the logs it rests on and where the light is now. Tapping a log or the
 * next light's flag explains it under the chart.
 *
 * @param numbers light numbers by crossing id
 */
@Composable
fun CycleDiagram(forecast: Forecast.Known, nowMs: Long, numbers: Map<String, Long>, modifier: Modifier = Modifier) {
    val chart = remember(forecast.pattern) { cycleChart(forecast.pattern) }
    var selection by remember(chart) { mutableStateOf<Selection?>(null) }
    val nextNames = chart.next?.lightIds?.mapNotNull { numbers[it] }?.sorted().orEmpty()

    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surfaceContainerLow.luminance() < 0.5f
    val palette = Palette(
        red = if (dark) Color(0xFFEF5350) else Color(0xFFC62828),
        green = if (dark) Color(0xFF66BB6A) else Color(0xFF2E7D32),
        surface = scheme.surfaceContainerLow,
        ink = scheme.onSurface
    )
    val measurer = rememberTextMeasurer()
    val labels = MaterialTheme.typography.labelSmall
    val cursorAlpha = when (forecast.trust) {
        Trust.HIGH -> 1f
        Trust.MEDIUM -> 0.6f
        Trust.LOW -> 0.35f
    }
    val cursor = chart.x(nowMs)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(TOP + LABEL + LINE * max(chart.lines, 1) + PAD + TICKS)
                .semantics { contentDescription = chart.description() }
                .pointerInput(chart, nextNames) {
                    detectTapGestures { tap ->
                        val g = Geometry(size.width.toFloat(), this, chart)
                        val next = chart.next
                        val tapped = when {
                            next != null && nextNames.isNotEmpty() && tap.y < g.rowsTop &&
                                abs(g.px(next.x) - tap.x) < TAP.toPx() -> Selection.Next
                            else -> chart.readingAt(
                                g.seconds(tap.x),
                                floor((tap.y - g.rowsTop) / g.line).toInt(),
                                (TAP.toPx() / g.pps).toDouble()
                            )?.let { Selection.Of(it) }
                        }
                        selection = if (tapped == selection) null else tapped
                    }
                }
        ) {
            val g = Geometry(size.width, this, chart)
            drawBand(chart, g, palette)
            drawLengths(chart, g, palette, measurer, labels)
            for (reading in chart.readings) {
                drawReading(reading, chart.cycleSeconds.toDouble(), g, palette, chosen = (selection as? Selection.Of)?.reading == reading)
            }
            if (nextNames.isNotEmpty()) chart.next?.let {
                drawNext(it.x, "n° ${nextNames.joinToString(" · ")}", g, palette, measurer, labels, selection == Selection.Next)
            }
            drawCursor(g.px(cursor), g, (if (forecast.isGreen) palette.green else palette.red).copy(alpha = cursorAlpha))
        }
        val explained = when (val chosen = selection) {
            is Selection.Of -> chosen.reading.observation.detail()
            Selection.Next -> nextGreenDetail(nextNames.map(::lightName))
            null -> CHART_LEGEND
        }
        Text(explained, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        chart.hiddenNote()?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
    }
}

private class Geometry(width: Float, density: Density, chart: CycleChart) : Density by density {
    val side = SIDE.toPx()
    val pps = (width - 2 * side) / chart.cycleSeconds
    val top = TOP.toPx()
    val rowsTop = (TOP + LABEL).toPx()
    val line = LINE.toPx()
    val bottom = rowsTop + max(chart.lines, 1) * line + PAD.toPx()

    fun px(seconds: Double): Float = side + (seconds * pps).toFloat()
    fun seconds(px: Float): Double = ((px - side) / pps).toDouble()
    fun rowY(line: Int): Float = rowsTop + line * this.line + this.line / 2
}

private fun DrawScope.drawBand(chart: CycleChart, g: Geometry, p: Palette) {
    for (zone in chart.zones) {
        val left = g.px(zone.from)
        val right = g.px(zone.to)
        when (zone.kind) {
            ZoneKind.RED -> drawRect(p.red.copy(alpha = 0.13f), Offset(left, g.top), Size(right - left, g.bottom - g.top))
            ZoneKind.GREEN -> drawRect(p.green.copy(alpha = 0.16f), Offset(left, g.top), Size(right - left, g.bottom - g.top))
            ZoneKind.UNSURE -> clipRect(left, g.top, right, g.bottom) {
                // Either colour: stripes of both.
                val height = g.bottom - g.top
                val step = 5.dp.toPx()
                var x = left - height
                var i = 0
                while (x < right) {
                    drawLine(
                        (if (i % 2 == 0) p.red else p.green).copy(alpha = 0.45f),
                        Offset(x, g.bottom), Offset(x + height, g.top), strokeWidth = 1.5.dp.toPx()
                    )
                    x += step
                    i++
                }
            }
        }
    }
    val edge = p.ink.copy(alpha = 0.4f)
    drawLine(edge, Offset(g.px(0.0), g.top), Offset(g.px(chart.cycleSeconds.toDouble()), g.top), 1.dp.toPx())
    drawLine(edge, Offset(g.px(0.0), g.bottom), Offset(g.px(chart.cycleSeconds.toDouble()), g.bottom), 1.dp.toPx())
    for (start in chart.visitStarts.drop(1)) {
        val y = g.rowsTop + start * g.line
        drawLine(p.ink.copy(alpha = 0.12f), Offset(g.px(0.0), y), Offset(g.px(chart.cycleSeconds.toDouble()), y), 1.dp.toPx())
    }
    for (change in chart.changes) {
        val x = g.px(change.x)
        drawLine(
            p.ink.copy(alpha = 0.55f), Offset(x, g.top), Offset(x, g.bottom), 1.5.dp.toPx(),
            pathEffect = if (change.observed) null else PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
        )
    }
    // Every 10 s from the start of green, which gets a longer one.
    val start = chart.greenStartX
    for (k in -floor(start / 10).toInt()..floor((chart.cycleSeconds - start) / 10).toInt()) {
        val x = g.px(start + 10 * k)
        val length = if (k == 0) TICKS.toPx() else TICKS.toPx() * 0.6f
        drawLine(p.ink.copy(alpha = 0.5f), Offset(x, g.bottom), Offset(x, g.bottom + length), 1.dp.toPx())
    }
}

private fun DrawScope.drawLengths(chart: CycleChart, g: Geometry, p: Palette, measurer: TextMeasurer, style: TextStyle) {
    fun label(text: String, from: Double, to: Double, color: Color) {
        val layout = measurer.measure(text, style.copy(color = color, fontWeight = FontWeight.Bold))
        val centre = (g.px(from) + g.px(to)) / 2
        val left = (centre - layout.size.width / 2).coerceIn(g.side, size.width - g.side - layout.size.width)
        drawText(layout, topLeft = Offset(left, g.top + (LABEL.toPx() - layout.size.height) / 2))
    }
    label(chart.redLabel(), 0.0, chart.zones.firstOrNull()?.takeIf { it.kind == ZoneKind.RED }?.to ?: chart.greenStartX, p.red)
    label(chart.greenLabel(), chart.greenStartX, minOf(chart.greenEndX, chart.cycleSeconds.toDouble()), p.green)
}

private fun DrawScope.drawReading(reading: ChartReading, cycle: Double, g: Geometry, p: Palette, chosen: Boolean) {
    val alpha = if (reading.faded) 0.35f else 1f
    val y = g.rowY(reading.line)
    fun colour(isRed: Boolean) = (if (isRed) p.red else p.green).copy(alpha = alpha)
    fun segment(from: Double, to: Double, color: Color, width: Float) {
        val a = from.coerceIn(0.0, cycle)
        val b = to.coerceIn(0.0, cycle)
        if (b > a) drawLine(color, Offset(g.px(a), y), Offset(g.px(b), y), width, cap = StrokeCap.Round)
    }

    // Lines first, shapes over them.
    for (mark in reading.marks) when (mark) {
        is Mark.Stretch -> {
            val width = 2.5.dp.toPx()
            segment(mark.from, mark.from + mark.length, colour(mark.isRed), width)
            if (mark.from + mark.length > cycle) segment(0.0, mark.from + mark.length - cycle, colour(mark.isRed), width)
            val tick = 3.5.dp.toPx()
            drawLine(colour(mark.isRed), Offset(g.px(mark.from), y - tick), Offset(g.px(mark.from), y + tick), 1.5.dp.toPx())
        }
        is Mark.Change -> {
            val width = 1.5.dp.toPx()
            segment(mark.low, mark.x, colour(mark.toGreen), width)
            segment(mark.x, mark.high, colour(!mark.toGreen), width)
            val tick = 3.dp.toPx()
            for ((end, isRed) in listOf(mark.low to mark.toGreen, mark.high to !mark.toGreen)) {
                if (end in 0.0..cycle) drawLine(colour(isRed), Offset(g.px(end), y - tick), Offset(g.px(end), y + tick), width)
            }
        }
        is Mark.Point -> Unit
    }
    for (mark in reading.marks) {
        val x = when (mark) {
            is Mark.Point -> g.px(mark.x).also { drawPoint(it, y, mark.isRed, reading.tapped, p, alpha) }
            is Mark.Change -> g.px(mark.x).also { drawChange(it, y, mark.toGreen, reading.tapped, p, alpha) }
            is Mark.Stretch -> null
        }
        if (chosen && x != null) drawCircle(p.ink, 9.dp.toPx(), Offset(x, y), style = Stroke(1.5.dp.toPx()))
    }
}

/** Round for green and square for red, as on the map. Filled when tapped, hollow when worked out. */
private fun DrawScope.drawPoint(x: Float, y: Float, isRed: Boolean, filled: Boolean, p: Palette, alpha: Float) {
    val r = 4.5.dp.toPx()
    val left = half(x, y, r, isRed, toLeft = true)
    val right = half(x, y, r, isRed, toLeft = false)
    for (path in listOf(left, right)) drawHalf(path, if (isRed) p.red else p.green, filled, p, alpha)
}

/** Half of each: the colour before on the left. */
private fun DrawScope.drawChange(x: Float, y: Float, toGreen: Boolean, filled: Boolean, p: Palette, alpha: Float) {
    val r = 5.5.dp.toPx()
    drawHalf(half(x, y, r, isRed = toGreen, toLeft = true), if (toGreen) p.red else p.green, filled, p, alpha)
    drawHalf(half(x, y, r, isRed = !toGreen, toLeft = false), if (toGreen) p.green else p.red, filled, p, alpha)
}

private fun half(x: Float, y: Float, r: Float, isRed: Boolean, toLeft: Boolean): Path = Path().apply {
    if (isRed) {
        val h = r * 0.85f
        addRect(Rect(if (toLeft) x - h else x, y - h, if (toLeft) x else x + h, y + h))
    } else {
        arcTo(Rect(Offset(x, y), r), if (toLeft) 90f else -90f, 180f, forceMoveTo = true)
        close()
    }
}

private fun DrawScope.drawHalf(path: Path, color: Color, filled: Boolean, p: Palette, alpha: Float) {
    drawPath(path, p.surface, style = Stroke(3.dp.toPx())) // a halo over the stripes
    drawPath(path, if (filled) color.copy(alpha = alpha) else p.surface)
    if (!filled) drawPath(path, color.copy(alpha = alpha), style = Stroke(1.6.dp.toPx()))
}

private fun DrawScope.drawNext(
    seconds: Double, text: String, g: Geometry, p: Palette, measurer: TextMeasurer, style: TextStyle, chosen: Boolean
) {
    val x = g.px(seconds)
    drawLine(p.green, Offset(x, g.top - 3.dp.toPx()), Offset(x, g.top + LABEL.toPx() * 0.7f), (if (chosen) 3 else 2).dp.toPx())
    val layout = measurer.measure(text, style.copy(color = p.green, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal))
    val left = if (x + 3.dp.toPx() + layout.size.width <= size.width) x + 3.dp.toPx() else x - 3.dp.toPx() - layout.size.width
    drawText(layout, topLeft = Offset(left, (g.top - layout.size.height).coerceAtLeast(0f)))
}

private fun DrawScope.drawCursor(x: Float, g: Geometry, color: Color) {
    drawLine(color, Offset(x, g.top - 2.dp.toPx()), Offset(x, g.bottom), 2.dp.toPx())
    val half = 5.dp.toPx()
    drawPath(Path().apply {
        moveTo(x - half, 0f)
        lineTo(x + half, 0f)
        lineTo(x, g.top - 2.dp.toPx())
        close()
    }, color)
}

// Light n° 1 on a Sunday evening, with two visits: one wait that goes past the left edge, and a countdown.
private const val SUNDAY_MS = 1_796_569_200_000L + 6 * 86_400_000L // Sunday 13 December 2026, midnight in Korea

private fun sunday(hour: Int, minute: Int, second: Int) = SUNDAY_MS + ((hour * 60 + minute) * 60 + second) * 1000L

private val previewPattern = CyclePattern(
    windows = listOf(TimeWindow(DayKind.SUNDAY, 68_400, 71_000)),
    cycleSeconds = 120,
    confidence = 0.99,
    options = listOf(CycleOption(120, 0.99)),
    greenStart = Estimate(19 * 3600 + 10.0, 2.0),
    greenLength = Estimate(31.0, 14.0),
    greenMeasured = false,
    sameStartEveryDay = 0.97,
    logs = 4,
    days = 1,
    lastDay = LightTime(SUNDAY_MS).day,
    lastLogMs = sunday(19, 41, 30),
    observations = listOf(
        Observation.SetOff(sunday(19, 0, 12), sunday(18, 59, 30)),
        Observation.Green(sunday(19, 2, 25)),
        Observation.SetOff(sunday(19, 40, 12), sunday(19, 38, 20)),
        Observation.Seen(sunday(19, 41, 30), isRed = true, countdown = 40)
    ),
    nextGreen = NextGreen(listOf("b", "c"), Estimate(36.0, 3.0))
)

@Preview(name = "Clair", widthDp = 380)
@Preview(name = "Sombre", widthDp = 380, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CycleDiagramPreview() = ManualDataLoggerTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        val now = sunday(19, 44, 0)
        CycleDiagram(
            LightCycle("a", listOf(previewPattern)).at(now) as Forecast.Known,
            now,
            mapOf("b" to 2L, "c" to 3L),
            Modifier.padding(16.dp)
        )
    }
}
