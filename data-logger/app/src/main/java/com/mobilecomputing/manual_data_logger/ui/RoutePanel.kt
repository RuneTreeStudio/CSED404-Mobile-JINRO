package com.mobilecomputing.manual_data_logger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import kotlinx.coroutines.delay

private const val PACE_STEP_S = 15

/** Under the map while the user chooses a route, in place of the panel to record lights. */
@Composable
fun RoutePanel(state: RouteState, viewModel: RouteViewModel) {
    BackHandler(onBack = viewModel::stopChoosing)

    FloatingPanel {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Summary(state)
            StartChoice(state, viewModel)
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
                TextButton(onClick = viewModel::removeLastPoint, enabled = state.points.isNotEmpty()) {
                    Text(tr("Remove the point", "Retirer le point"))
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = viewModel::leaveNow, enabled = state.route != null && !state.busy) {
                    Text(tr("Start", "Partir"))
                }
            }
        }
    }
}

private val WINDOWS = listOf(StartWindow.Now, StartWindow.Within(5), StartWindow.Within(30), StartWindow.Today)

/** When the user would like to leave, then the best times found in it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StartChoice(state: RouteState, viewModel: RouteViewModel) {
    var picking by remember { mutableStateOf(false) }
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(tr("Leave", "Partir"), style = MaterialTheme.typography.labelLarge)
        for (window in WINDOWS) {
            FilterChip(
                selected = state.window == window,
                onClick = { viewModel.setWindow(window) },
                label = { Text(window.label()) }
            )
        }
        val chosen = state.window as? StartWindow.Between
        FilterChip(
            selected = chosen != null,
            onClick = { picking = true },
            label = { Text(chosen?.label() ?: tr("Choose…", "Choisir…")) }
        )
    }
    // The best first: the others in case it does not suit.
    if (state.slots.size > 1) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (slot in state.slots) {
                FilterChip(
                    selected = slot.departureMs == state.departureMs,
                    onClick = { viewModel.pickSlot(slot.departureMs) },
                    label = { Text(slot.label()) }
                )
            }
        }
    }
    if (picking) {
        BetweenDialog(
            initial = state.window as? StartWindow.Between,
            onDismiss = { picking = false },
            onConfirm = {
                picking = false
                viewModel.setWindow(it)
            }
        )
    }
}

/** From one time of the day to another. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BetweenDialog(initial: StartWindow.Between?, onDismiss: () -> Unit, onConfirm: (StartWindow.Between) -> Unit) {
    val now = java.time.LocalTime.now()
    val from = rememberTimePickerState(initial?.fromMinute?.div(60) ?: now.hour, initial?.fromMinute?.rem(60) ?: 0, is24Hour = true)
    val to = rememberTimePickerState(
        initial?.toMinute?.div(60) ?: ((now.hour + 2) % 24), initial?.toMinute?.rem(60) ?: 0, is24Hour = true
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Leave between", "Partir entre")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("From", "De"), style = MaterialTheme.typography.labelLarge)
                TimeInput(from)
                Text(tr("To", "À"), style = MaterialTheme.typography.labelLarge)
                TimeInput(to)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(StartWindow.Between(from.hour * 60 + from.minute, to.hour * 60 + to.minute))
            }) { Text(tr("Search", "Chercher")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "Annuler")) } }
    )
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
    var nowMs by remember { mutableLongStateOf(GpsClock.nowMs()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000 - GpsClock.nowMs() % 1_000)
            nowMs = GpsClock.nowMs()
        }
    }
    val (title, detail, note) = when {
        state.problem != null -> Triple(tr("No route", "Pas de parcours"), state.problem.text(), "")
        route != null -> {
            val slot = state.slots.find { it.departureMs == state.departureMs }
            Triple(route.summary(), route.lightsDetail(), bestStart(state.departureMs, nowMs, slot?.reliability))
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


fun planningRoute() = tr("Planning the route…", "Calcul du parcours…")

fun finishLabel() = tr("Finish", "Terminer")
