package com.mobilecomputing.manual_data_logger.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.routing.Route
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val PACE_STEP_S = 15
private val COMPACT_BUTTON = PaddingValues(horizontal = 16.dp, vertical = 8.dp) // four buttons on one line, in French too

/**
 * Under the map while the user chooses a route, in place of the panel to record lights.
 *
 * @param onSave keeps the route under a name, to run it again as it is
 */
@Composable
fun RoutePanel(state: RouteState, viewModel: RouteViewModel, onSave: (String, Route) -> Unit) {
    BackHandler(onBack = viewModel::stopChoosing)
    val context = LocalContext.current
    val route = state.route.takeIf { !state.busy } // while it is planned again, the one shown is no longer the one asked
    var naming by remember { mutableStateOf(false) }
    var kept by remember { mutableStateOf<Route?>(null) } // the route last saved, not to be saved twice
    val saved = route != null && route === kept

    FloatingPanel {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Summary(state)
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = state.loop,
                    onClick = { viewModel.setLoop(!state.loop) },
                    label = { Text(tr("Back to the start", "Revenir au départ")) }
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { viewModel.changePace(-PACE_STEP_S) }) {
                    Icon(Icons.Rounded.Remove, contentDescription = tr("Faster", "Plus vite"))
                }
                Text(formatPace(state.secondsPerKm))
                IconButton(onClick = { viewModel.changePace(PACE_STEP_S) }) {
                    Icon(Icons.Rounded.Add, contentDescription = tr("Slower", "Moins vite"))
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = viewModel::clear) {
                    Text(if (state.points.isEmpty()) cancelLabel() else tr("Clear", "Effacer"))
                }
                IconButton(onClick = viewModel::removeLastPoint, enabled = state.points.isNotEmpty()) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = tr("Remove the last point", "Retirer le dernier point")
                    )
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    onClick = { naming = true },
                    enabled = route != null && !saved,
                    contentPadding = COMPACT_BUTTON
                ) {
                    ButtonLabel(
                        if (saved) Icons.Rounded.BookmarkAdded else Icons.Rounded.BookmarkAdd,
                        if (saved) tr("Saved", "Gardé") else saveLabel()
                    )
                }
                Button(onClick = viewModel::leaveNow, enabled = route != null, contentPadding = COMPACT_BUTTON) {
                    Text(tr("Start", "Partir"))
                }
            }
        }
    }

    if (naming && route != null) {
        var name by rememberSaveable { mutableStateOf(defaultPlannedName(GpsClock.nowMs())) }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(tr("Save this route", "Garder ce parcours")) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(routeNameLabel()) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onSave(name, route)
                    kept = route
                    naming = false
                    Toast.makeText(context, tr("Saved to My routes", "Gardé dans Mes parcours"), Toast.LENGTH_SHORT).show()
                }) { Text(saveLabel()) }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text(cancelLabel()) } }
        )
    }
}

/** A status strip above the other panels, while the user runs along a route. */
@Composable
fun RouteProgressBar(state: RouteState, onClose: () -> Unit) {
    var nowMs by remember { mutableLongStateOf(GpsClock.nowMs()) }
    val counting = state.running && !state.departed
    LaunchedEffect(counting) {
        while (counting) {
            nowMs = GpsClock.nowMs()
            delay(250)
        }
    }
    val title = state.countdownTitle(nowMs) ?: state.progressTitle() ?: return
    FloatingPanel(shape = STATUS_PANEL, color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                state.progressDetail()?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (state.progress?.hasArrived == true) TextButton(onClick = onClose) { Text(finishLabel()) }
        }
    }
}

/** Always three lines high, so the map above does not move under the finger. */
@Composable
private fun Summary(state: RouteState) {
    val route = state.route
    val (title, detail, note) = when {
        state.problem != null -> Triple(tr("No route", "Pas de parcours"), state.problem.text(), "")
        route != null -> {
            val at = clockText(state.departureMs)
            Triple(
                route.summary(),
                route.lightsDetail(),
                tr("For a start at $at, replanned when you leave", "Pour un départ à $at, recalculé quand vous partez")
            )
        }
        state.busy -> Triple(planningRoute(), "", "")
        else -> Triple(
            tr("Where do you want to run?", "Où voulez-vous courir ?"),
            tr("Tap the map to place the finish.", "Touchez la carte pour placer l'arrivée."),
            tr("Tap again to go through other points.", "Touchez encore pour passer par d'autres points.")
        )
    }
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
    for (line in listOf(detail, note)) {
        Text(
            line,
            style = MaterialTheme.typography.bodySmall,
            color = if (state.problem != null) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** e.g. "18:42", on the phone's clock. */
fun clockText(epochMs: Long): String = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(epochMs))

fun planningRoute() = tr("Planning the route…", "Calcul du parcours…")

fun workingOutWaits() = tr("Working out the waits at the lights…", "Calcul des attentes aux feux…")

fun finishLabel() = tr("Finish", "Terminer")

/** "Garder": "Enregistrer" is to record a run. */
private fun saveLabel() = tr("Save", "Garder")
