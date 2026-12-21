package com.mobilecomputing.manual_data_logger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material.icons.rounded.WrongLocation
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.routing.Route
import kotlinx.coroutines.delay

/*
 * A route followed in its tab, as in a navigation app: a banner over the map says what comes next, and a card under it
 * when the run should end, with the lights on the way and the wait foreseen at each.
 */

private val BANNER_COLOR = Color(0xFF15324A) // navy, as in the user's mock-up: red and green belong to the lights
private val GPS_WARNING = Color(0xFFFFC94D) // amber, readable on the navy
private val STRIP_HEIGHT = 40.dp

/** Over the map while a route is followed in its tab, in place of the session's pill: what comes next. */
@Composable
fun RouteBanner(state: RouteState, stale: Boolean, modifier: Modifier = Modifier) {
    var nowMs by remember { mutableLongStateOf(GpsClock.nowMs()) }
    val counting = state.running && !state.departed && !state.paused
    LaunchedEffect(counting) {
        while (counting) {
            nowMs = GpsClock.nowMs()
            delay(250)
        }
    }
    val title = state.bannerTitle(nowMs) ?: when {
        state.route == null && state.habit != null -> workingOutWaits()
        state.route == null -> planningRoute()
        else -> findingPosition()
    }
    val detail = state.bannerDetail(nowMs)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = BANNER_COLOR,
        contentColor = Color.White,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(state.bannerIcon(nowMs), contentDescription = null, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                detail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (stale) {
                    Text(gpsLost(), style = MaterialTheme.typography.bodyMedium, color = GPS_WARNING, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

private fun RouteState.bannerIcon(nowMs: Long): ImageVector {
    val progress = progress
    return when {
        paused -> Icons.Rounded.Pause
        route == null -> Icons.Rounded.Route
        countdownTitle(nowMs) != null -> Icons.Rounded.Timer
        progress?.hasArrived == true -> Icons.Rounded.Flag
        progress?.isOff == true -> Icons.Rounded.WrongLocation
        progress?.ahead?.lights.isNullOrEmpty() -> Icons.AutoMirrored.Rounded.DirectionsRun
        else -> Icons.Rounded.Traffic
    }
}

/**
 * Under the map while a route is followed: when the run should end and how far it is, the lights on the way with the
 * wait foreseen at each, and how to pause or stop. At the end, the pace of the run can be shown.
 *
 * @param onViewPace with the run kept, once the route is finished
 */
@Composable
fun FollowPanel(route: RouteState, viewModel: RouteViewModel, onViewPace: (Long) -> Unit) {
    val arrived = route.progress?.hasArrived == true
    val planned = route.route
    FloatingPanel {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            route.habit?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (planned == null) {
                Text(
                    if (route.habit != null) workingOutWaits() else planningRoute(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Eta(route, planned, arrived)
                RouteStrip(planned, route.doneMetres, route.progress, dim = route.paused || arrived)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (arrived) {
                    route.runId?.let { id ->
                        OutlinedButton(onClick = { onViewPace(id) }) {
                            ButtonLabel(Icons.AutoMirrored.Rounded.ShowChart, viewPaceLabel())
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = viewModel::clear) { ButtonLabel(Icons.Rounded.Flag, finishLabel()) }
                } else {
                    if (route.paused) {
                        Button(onClick = viewModel::resume) { ButtonLabel(Icons.Rounded.PlayArrow, resumeLabel()) }
                    } else if (route.departed) {
                        OutlinedButton(onClick = viewModel::pause, enabled = !route.busy) {
                            ButtonLabel(Icons.Rounded.Pause, pauseLabel())
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = viewModel::clear) { ButtonLabel(Icons.Rounded.Stop, stopLabel()) }
                }
            }
        }
    }
}

/** e.g. "8 min  arrive 18:42 ··· 650 m". The minutes count from now, the waits and any countdown to leave included. */
@Composable
private fun Eta(route: RouteState, planned: Route, arrived: Boolean) {
    val progress = route.progress
    val seconds = progress?.ahead?.seconds ?: planned.seconds
    val arrivalMs = progress?.arrivalMs?.takeIf { it > 0 } ?: (route.departureMs + (planned.seconds * 1000).toLong())
    val big = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum")
    Row(Modifier.fillMaxWidth()) {
        when {
            arrived -> Text(tr("Route finished", "Parcours terminé"), style = big, fontWeight = FontWeight.Bold)
            route.paused -> Text(pausedLabel(), style = big, fontWeight = FontWeight.Bold)
            else -> {
                Text(minutesLeft(seconds), modifier = Modifier.alignByBaseline(), style = big, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text(
                    arrivalText(clockText(arrivalMs)),
                    modifier = Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.weight(1f))
        if (!arrived) {
            Text(
                formatDistance(progress?.ahead?.metres ?: planned.metres),
                modifier = Modifier.alignByBaseline(),
                style = big,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/**
 * The whole run from left to right, the part run in its colour, the runner on it, and each light with the wait
 * expected there: in the route's colour where there is one to wait, as the labels on the map were. A route planned
 * again starts where the runner was: [before] is what they had run until then, so that the strip does not start over.
 */
@Composable
private fun RouteStrip(route: Route, before: Double, progress: RouteProgress?, dim: Boolean) {
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
    val colors = MaterialTheme.colorScheme
    val ahead = progress?.ahead?.lights ?: route.lights
    val metres = progress?.metres ?: 0.0
    val description = stripDescription(ahead)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(STRIP_HEIGHT)
            .alpha(if (dim) 0.4f else 1f)
            .semantics { contentDescription = description }
    ) {
        val start = 8.dp.toPx()
        val end = size.width - 8.dp.toPx()
        val trackY = size.height - 8.dp.toPx()
        val total = before + route.metres
        val marks = stripMarks(route.lights, ahead, total, before, start, end, size.width, 6.dp.toPx()) {
            measurer.measure(it, labelStyle).size.width.toFloat()
        }
        val here = stripX(before + metres, total, start, end)
        val track = 6.dp.toPx()
        drawLine(colors.surfaceVariant, Offset(start, trackY), Offset(end, trackY), track, StrokeCap.Round)
        drawLine(ROUTE_COLOR, Offset(start, trackY), Offset(here, trackY), track, StrokeCap.Round)
        // The finish, a ring at the end.
        drawCircle(colors.onSurface, 6.dp.toPx(), Offset(end, trackY))
        drawCircle(colors.surface, 3.dp.toPx(), Offset(end, trackY))
        for (mark in marks) {
            drawCircle(colors.surface, 5.5f.dp.toPx(), Offset(mark.x, trackY))
            drawCircle(if (mark.passed) colors.outline else colors.onSurface, 3.5f.dp.toPx(), Offset(mark.x, trackY))
            val label = mark.label ?: continue
            val text = measurer.measure(label, labelStyle.copy(color = if (mark.waits) ROUTE_COLOR else colors.onSurfaceVariant))
            drawText(text, topLeft = Offset(mark.labelX - text.size.width / 2f, trackY - 10.dp.toPx() - text.size.height))
        }
        drawCircle(Color.White, 8.dp.toPx(), Offset(here, trackY))
        drawCircle(ROUTE_COLOR, 6.dp.toPx(), Offset(here, trackY))
    }
}
