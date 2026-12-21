package com.mobilecomputing.manual_data_logger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.routing.LightLine
import com.mobilecomputing.manual_data_logger.routing.RunPace
import com.mobilecomputing.manual_data_logger.routing.RunTrace
import com.mobilecomputing.manual_data_logger.routing.StopKind
import com.mobilecomputing.manual_data_logger.routing.pace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * The pace of one run over its time. Every stop drops to the floor of the chart, so that the time lost at the lights
 * shows at a glance: shaded red with a light over it, apart from the waits to leave the app advised, in navy, and the
 * other stops, in grey.
 */

private val CHART_HEIGHT = 150.dp
private val TIME_AXIS = 16.dp // under the chart, for the minutes
private val LIGHT_STOP_COLOR = Color(0xFFE53935)
private val WAIT_COLOR = Color(0xFF15324A) // the navy of the route's banner, which counts down to leaving

/**
 * @param subtitle e.g. its distance and when it was run
 * @param lights the crossings with a light, to tell the stops at a light from the others
 * @param lineColor the colour of the run's kind: recorded, or following a route
 * @param onDelete null where the run cannot be deleted from here
 */
@Composable
fun PacePanel(
    title: String,
    subtitle: String,
    trace: RunTrace,
    lights: List<LightLine>,
    lineColor: Color,
    onBack: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    BackHandler(onBack = onBack)
    val pace by produceState<RunPace?>(null, trace, lights) {
        value = withContext(Dispatchers.Default) { trace.pace(lights) }
    }
    var deleting by remember { mutableStateOf(false) }
    RunCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = backLabel()) }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (onDelete != null) {
                IconButton(onClick = { deleting = true }) { Icon(Icons.Rounded.Delete, contentDescription = deleteLabel()) }
            }
        }
        val shown = pace
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Stat(formatDuration(trace.durationMs), tr("Time", "Durée"), Modifier.weight(1f))
            Stat(
                shown?.let { formatDuration(it.atLightsMs) } ?: "–",
                shown?.let { atLightsDetail(it.lightStops) } ?: atLightsLabel(),
                Modifier.weight(1f)
            )
            Stat(averagePace(trace.metres, trace.durationMs) ?: "–", tr("Average pace", "Allure moyenne"), Modifier.weight(1f))
        }
        if (shown == null) {
            Spacer(Modifier.height(CHART_HEIGHT))
        } else {
            PaceCanvas(shown, lineColor)
            Legend(shown)
        }
    }
    if (deleting) {
        Confirm(
            title = tr("Delete this run?", "Supprimer cette course ?"),
            text = tr(
                "Its pace cannot be recovered. The route stays in My routes.",
                "Son allure ne pourra pas être retrouvée. Le parcours reste dans Mes parcours."
            ),
            onConfirm = {
                deleting = false
                onDelete?.invoke()
            },
            onDismiss = { deleting = false }
        )
    }
}

@Composable
private fun PaceCanvas(pace: RunPace, lineColor: Color) {
    val chart = remember(pace) { paceChart(pace) }
    val measurer = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val tickStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant, fontFeatureSettings = "tnum")
    val light = rememberVectorPainter(Icons.Rounded.Traffic)
    val description = paceDescription(pace.atLightsMs, pace.lightStops, pace.waitingToLeaveMs, pace.otherStopsMs)
    val stopped = stoppedLabel()
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(CHART_HEIGHT)
            .semantics { contentDescription = description }
    ) {
        val width = size.width
        val plot = size.height - TIME_AXIS.toPx()
        fun x(share: Double) = (share * width).toFloat()
        fun y(share: Double) = (share * plot).toFloat()
        val thin = 1.dp.toPx()

        for (band in chart.bands) {
            val left = x(band.from)
            drawRect(bandColor(band.kind, colors), Offset(left, 0f), Size(maxOf(x(band.to) - left, thin), plot))
        }
        for (tick in chart.paceTicks) drawLine(colors.outlineVariant, Offset(0f, y(tick.at)), Offset(width, y(tick.at)), thin)
        drawLine(colors.outline, Offset(0f, y(PACE_FLOOR)), Offset(width, y(PACE_FLOOR)), thin)
        val dashes = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        for (cut in chart.cuts) drawLine(colors.outline, Offset(x(cut), 0f), Offset(x(cut), plot), thin, pathEffect = dashes)

        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        for (line in chart.lines) {
            val first = line.firstOrNull() ?: continue
            if (line.size == 1) {
                drawCircle(lineColor, stroke.width, Offset(x(first.x), y(first.y)))
                continue
            }
            val path = Path().apply {
                moveTo(x(first.x), y(first.y))
                for (point in line.drop(1)) lineTo(x(point.x), y(point.y))
            }
            drawPath(path, lineColor, style = stroke)
        }

        // A light over each stop at one, small enough to leave the line in view.
        val glyph = 12.dp.toPx()
        for (band in chart.bands.filter { it.kind == StopKind.LIGHT }) {
            translate(left = x((band.from + band.to) / 2) - glyph / 2, top = 1.dp.toPx()) {
                with(light) { draw(Size(glyph, glyph), colorFilter = ColorFilter.tint(LIGHT_STOP_COLOR)) }
            }
        }

        // The paces under their lines on the left; the floor on the right, above its line.
        for (tick in chart.paceTicks) {
            drawText(measurer.measure(tick.label, tickStyle), topLeft = Offset(2.dp.toPx(), y(tick.at) + thin))
        }
        val floor = measurer.measure(stopped, tickStyle)
        drawText(floor, topLeft = Offset(width - floor.size.width - 2.dp.toPx(), y(PACE_FLOOR) - floor.size.height - thin))
        for (tick in chart.timeTicks) {
            val text = measurer.measure(tick.label, tickStyle)
            val left = (x(tick.at) - text.size.width / 2f).coerceIn(0f, maxOf(0f, width - text.size.width))
            drawText(text, topLeft = Offset(left, plot + 2.dp.toPx()))
        }
    }
}

/** What the shades mean, only those the run has, with the time of each kind of wait not counted above. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(pace: RunPace) {
    val colors = MaterialTheme.colorScheme
    val entries = listOfNotNull(
        (bandColor(StopKind.LIGHT, colors) to atLightsLabel()).takeIf { pace.lightStops > 0 },
        (bandColor(StopKind.START, colors) to "${waitingToLeaveLabel()} ${formatDuration(pace.waitingToLeaveMs)}")
            .takeIf { pace.waitingToLeaveMs >= 1_000 },
        (bandColor(StopKind.OTHER, colors) to "${otherStopsLabel()} ${formatDuration(pace.otherStopsMs)}")
            .takeIf { pace.otherStopsMs >= 1_000 }
    )
    if (entries.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((color, label) in entries) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(
                    Modifier
                        .size(10.dp)
                        .background(color.copy(alpha = minOf(1f, color.alpha * 3)), RoundedCornerShape(2.dp))
                )
                Spacer(Modifier.width(4.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

private fun bandColor(kind: StopKind, colors: ColorScheme): Color = when (kind) {
    StopKind.LIGHT -> LIGHT_STOP_COLOR.copy(alpha = 0.16f)
    StopKind.START -> WAIT_COLOR.copy(alpha = 0.14f)
    StopKind.OTHER -> colors.onSurface.copy(alpha = 0.08f)
}
