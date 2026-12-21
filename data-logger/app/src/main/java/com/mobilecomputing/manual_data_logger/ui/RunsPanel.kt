package com.mobilecomputing.manual_data_logger.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.data.db.RunKind
import com.mobilecomputing.manual_data_logger.data.db.RunRoute
import com.mobilecomputing.manual_data_logger.data.db.RunSummary
import com.mobilecomputing.manual_data_logger.routing.TrackState
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import kotlinx.coroutines.delay

private val RECORD_COLOR = Color(0xFFD84315) // the track's orange, dark enough for white text

/**
 * The Routes sheet, under the full map. Recording a run comes first, then planning a route, then the routes kept to run
 * again, in a list of their own so that they are not in the way. Only one thing at a time.
 *
 * @param selected the saved route the user looks at, shown whole on the map
 * @param selectedLights how many lights [selected] goes across, once counted
 * @param listOpen whether the list of saved routes is shown, in place of the buttons; back from [selected] goes to it
 * @param listMaxHeight how high the list of saved routes may grow, so the map keeps most of the screen
 * @param onRecord called as a run starts being recorded, once the session is started
 * @param openRunId the run whose pace is shown, with [openRun] once it is read
 * @param runsOf the saved route whose runs are listed, from its card; back goes to that card
 */
@Composable
fun RunsPanel(
    state: SensingState,
    viewModel: TrafficLightViewModel,
    runs: RunsViewModel,
    routeViewModel: RouteViewModel,
    selected: RunRoute?,
    selectedLights: Int?,
    onSelect: (RunRoute?) -> Unit,
    listOpen: Boolean,
    onListOpen: (Boolean) -> Unit,
    listMaxHeight: Dp,
    onRecord: () -> Unit,
    openRunId: Long?,
    openRun: OpenRun?,
    onOpenRun: (Long?) -> Unit,
    runsOf: Long?,
    onRunsOf: (Long?) -> Unit
) {
    val track by runs.track.collectAsState()
    val route by routeViewModel.state.collectAsState()
    val saved by runs.saved.collectAsState()
    val done by runs.runs.collectAsState()
    val crossings by viewModel.crossings.collectAsState()
    val lights = remember(crossings) { crossings.lightLines() }
    var showRuns by rememberSaveable { mutableStateOf(false) } // in the list: the runs rather than the routes
    var paceOpen by rememberSaveable { mutableStateOf(false) } // the pace of the run finished and not saved yet
    LaunchedEffect(track?.finished) { if (track?.finished != true) paceOpen = false }
    val start = rememberSessionStarter(viewModel, state.running)
    val record = {
        start {
            runs.startRecording()
            onRecord()
        }
    }
    val shown = track
    val names = saved.associate { it.id to it.name } // a run shows the name its route has now
    when {
        shown != null && shown.finished && paceOpen -> {
            val trace = remember(shown) { runs.recordedTrace() }
            if (trace == null) paceOpen = false
            else PacePanel(
                title = runFinishedTitle(),
                subtitle = runDetail(shown.metres, shown.activeBeforeMs, runs.startedAt),
                trace = trace,
                lights = lights,
                lineColor = TRACK_COLOR,
                onBack = { paceOpen = false }
            )
        }
        shown != null && shown.finished -> SaveRunCard(
            shown, runs,
            onResume = { start(runs::reopen) },
            onViewPace = { paceOpen = true }
        )
        shown != null -> RecordingCard(shown, state, runs)
        route.choosing -> RoutePanel(route, routeViewModel, onSave = runs::savePlanned)
        route.running || route.busy -> FollowPanel(route, routeViewModel, onViewPace = { id ->
            routeViewModel.clear()
            onOpenRun(id)
        })
        openRunId != null -> if (openRun != null) {
            val record = openRun.record
            PacePanel(
                title = runName(record.routeId?.let(names::get) ?: record.routeName),
                subtitle = runDetail(record.metres, record.durationMs, record.startedAt),
                trace = openRun.trace,
                lights = lights,
                lineColor = if (record.kind == RunKind.RECORDED) TRACK_COLOR else ROUTE_COLOR,
                onBack = { onOpenRun(null) },
                onDelete = {
                    runs.deleteRun(record.id)
                    onOpenRun(null)
                }
            )
        }
        runsOf != null -> RunsList(
            title = names[runsOf]?.let { "${runsTitle()} · $it" } ?: runsTitle(),
            runs = done.filter { it.routeId == runsOf },
            names = names,
            listMaxHeight = listMaxHeight,
            onOpen = onOpenRun,
            onBack = { onRunsOf(null) }
        )
        selected != null -> SavedRunCard(
            selected,
            selectedLights,
            pastRuns = done.count { it.routeId == selected.id },
            onRun = {
                start { routeViewModel.runSaved(selected) }
                onSelect(null)
                onListOpen(false) // once the run is over, the buttons
            },
            onPastRuns = { onRunsOf(selected.id) },
            onRename = { runs.rename(selected, it) },
            onDelete = {
                runs.delete(selected)
                onSelect(null)
            },
            onBack = { onSelect(null) }
        )
        listOpen && showRuns -> RunsList(
            title = myRoutesTitle(),
            runs = done,
            names = names,
            listMaxHeight = listMaxHeight,
            onOpen = onOpenRun,
            onBack = { onListOpen(false) },
            switch = { ListSwitch(showRuns = true, onShowRuns = { showRuns = it }) }
        )
        listOpen -> SavedRoutesList(
            saved, listMaxHeight,
            onSelect = onSelect,
            onBack = { onListOpen(false) },
            switch = { ListSwitch(showRuns = false, onShowRuns = { showRuns = it }) }
        )
        else -> RunsHome(
            onRecord = record,
            onPlan = { start(routeViewModel::choose) },
            onOpenList = { onListOpen(true) }
        )
    }
}

/**
 * Where to start: recording first, as a sports tracker does. The buttons lie straight on the map, nearest the thumb;
 * the saved routes are one tap away, under their own button, rather than over the map.
 */
@Composable
private fun RunsHome(onRecord: () -> Unit, onPlan: () -> Unit, onOpenList: () -> Unit) {
    PanelStack {
        // In a pocket, the phone may freeze the app a couple of minutes into the run.
        BatteryExemptionPanel()
        Button(
            onClick = onRecord,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = RECORD_COLOR, contentColor = Color.White),
            elevation = floatingButtonElevation()
        ) {
            ButtonLabel(Icons.Rounded.FiberManualRecord, tr("Record a run", "Enregistrer un parcours"))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(PANEL_GAP)) {
            MapButton(Icons.Rounded.TurnRight, tr("Plan a route", "Planifier"), onPlan, Modifier.weight(1f))
            MapButton(Icons.Rounded.Bookmarks, myRoutesTitle(), onOpenList, Modifier.weight(1f))
        }
    }
}

/** Filled like the map's own buttons: an outline alone would not read over the streets. */
@Composable
private fun MapButton(icon: ImageVector, text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary
        ),
        elevation = floatingButtonElevation(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    ) {
        ButtonLabel(icon, text)
    }
}

/** The routes kept to run again, newest first, recorded or planned. Touching one shows it whole on the map. */
@Composable
private fun SavedRoutesList(
    saved: List<RunRoute>,
    listMaxHeight: Dp,
    onSelect: (RunRoute) -> Unit,
    onBack: () -> Unit,
    switch: @Composable () -> Unit
) {
    BackHandler(onBack = onBack)
    FloatingPanel {
        Column(Modifier.padding(bottom = 4.dp)) {
            ListHeader(myRoutesTitle(), onBack)
            switch()
            if (saved.isEmpty()) {
                Text(
                    tr(
                        "No routes yet. Record a run or plan a route, then save it: it will be here.",
                        "Aucun parcours pour l'instant. Enregistrez une course ou planifiez un parcours, puis gardez-le : il sera ici."
                    ),
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(Modifier.heightIn(max = listMaxHeight)) {
                    items(saved, key = { it.id }) { run ->
                        ListItem(
                            leadingContent = {
                                Icon(
                                    if (run.planned) Icons.Rounded.TurnRight else Icons.AutoMirrored.Rounded.DirectionsRun,
                                    contentDescription = if (run.planned) tr("Planned", "Planifié")
                                    else tr("Recorded", "Enregistré")
                                )
                            },
                            headlineContent = { Text(run.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(savedRunDetail(run.metres, null, run.createdAt)) },
                            modifier = Modifier.clickable { onSelect(run) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Every run done, newest first: recorded, or following a route. Touching one shows its pace, and its way on the map.
 *
 * @param names the routes kept, by id: a run shows the name its route has now
 * @param switch between the routes and the runs, when this is the list of My routes
 */
@Composable
private fun RunsList(
    title: String,
    runs: List<RunSummary>,
    names: Map<Long, String>,
    listMaxHeight: Dp,
    onOpen: (Long) -> Unit,
    onBack: () -> Unit,
    switch: (@Composable () -> Unit)? = null
) {
    BackHandler(onBack = onBack)
    FloatingPanel {
        Column(Modifier.padding(bottom = 4.dp)) {
            ListHeader(title, onBack)
            switch?.invoke()
            if (runs.isEmpty()) {
                Text(
                    tr(
                        "No runs yet. Each run recorded or followed here will be listed, with its pace.",
                        "Aucune course pour l'instant. Chaque course enregistrée ou suivie ici sera listée, avec son allure."
                    ),
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(Modifier.heightIn(max = listMaxHeight)) {
                    items(runs, key = { it.id }) { run ->
                        ListItem(
                            leadingContent = {
                                Icon(
                                    when (run.kind) {
                                        RunKind.RECORDED -> Icons.Rounded.FiberManualRecord
                                        RunKind.SAVED -> Icons.Rounded.Bookmarks
                                        RunKind.PLANNED -> Icons.Rounded.TurnRight
                                    },
                                    contentDescription = when (run.kind) {
                                        RunKind.RECORDED -> tr("Recorded", "Enregistrée")
                                        RunKind.SAVED -> tr("Saved route", "Parcours gardé")
                                        RunKind.PLANNED -> tr("Planned", "Planifiée")
                                    }
                                )
                            },
                            headlineContent = {
                                Text(
                                    runName(run.routeId?.let(names::get) ?: run.routeName),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            supportingContent = { Text(runDetail(run.metres, run.durationMs, run.startedAt)) },
                            modifier = Modifier.clickable { onOpen(run.id) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ListHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.padding(start = 4.dp, end = 16.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = backLabel())
        }
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The routes kept to run again, or the runs done. */
@Composable
private fun ListSwitch(showRuns: Boolean, onShowRuns: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
    ) {
        val labels = listOf(tr("Routes", "Parcours"), runsTitle())
        labels.forEachIndexed { i, label ->
            SegmentedButton(
                selected = showRuns == (i == 1),
                onClick = { onShowRuns(i == 1) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = labels.size)
            ) { Text(label) }
        }
    }
}

/** What a sports tracker shows during a run, and how to pause or end it. */
@Composable
private fun RecordingCard(track: TrackState, state: SensingState, runs: RunsViewModel) {
    var nowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(track.recording) {
        while (track.recording) {
            nowMs = SystemClock.elapsedRealtime()
            delay(250)
        }
    }
    val stale = isStale(state.fix)
    val activeMs = track.activeMs(nowMs)
    RunCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Stat(formatKm(track.metres), "Distance")
            Stat(formatDuration(activeMs), if (track.paused) tr("Paused", "En pause") else tr("Time", "Durée"))
            Stat(averagePace(track.metres, activeMs) ?: "–", tr("Average pace", "Allure moyenne"))
        }
        when {
            state.fix == null -> Note(findingPosition())
            stale -> Note(gpsLost(), error = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (track.paused) {
                Button(onClick = runs::resume) { ButtonLabel(Icons.Rounded.PlayArrow, resumeLabel()) }
            } else {
                OutlinedButton(onClick = runs::pause) { ButtonLabel(Icons.Rounded.Pause, pauseLabel()) }
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = runs::finish,
                colors = ButtonDefaults.buttonColors(containerColor = RECORD_COLOR, contentColor = Color.White)
            ) { ButtonLabel(Icons.Rounded.Stop, finishLabel()) }
        }
    }
}

/** A finished run: kept as a habit route, or not. Until then it is not lost, even if the session stops. */
@Composable
private fun SaveRunCard(track: TrackState, runs: RunsViewModel, onResume: () -> Unit, onViewPace: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(defaultRunName(runs.startedAt)) }
    var discarding by remember { mutableStateOf(false) }
    val savable = track.segments.sumOf { it.size } >= 2
    RunCard(Modifier.imePadding()) {
        Text(runFinishedTitle(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            runSummary(track.metres, track.activeBeforeMs),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (savable) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(routeNameLabel()) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = { runs.save(name) }, modifier = Modifier.fillMaxWidth()) {
                Text(tr("Save to My routes", "Garder dans Mes parcours"))
            }
        } else {
            // A run needs two positions at least 5 m apart: standing still, or without GPS, there are not.
            Note(
                tr(
                    "No movement was recorded: there is nothing to keep.",
                    "Aucun déplacement n'a été enregistré : il n'y a rien à garder."
                ),
                error = true
            )
        }
        Row {
            TextButton(onClick = onResume) { Text(resumeLabel()) }
            if (savable) TextButton(onClick = onViewPace) { Text(viewPaceLabel()) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { if (savable) discarding = true else runs.discard() }) {
                Text(deleteLabel(), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (discarding) {
        Confirm(
            title = tr("Delete this run?", "Supprimer cette course ?"),
            text = tr(
                "It was not saved: it cannot be recovered.",
                "Elle n'a pas été gardée : elle ne pourra pas être retrouvée."
            ),
            onConfirm = {
                discarding = false
                runs.discard()
            },
            onDismiss = { discarding = false }
        )
    }
}

/** One saved route, shown whole on the map. Back goes to the list. */
@Composable
private fun SavedRunCard(
    route: RunRoute,
    lights: Int?,
    pastRuns: Int,
    onRun: () -> Unit,
    onPastRuns: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    var renaming by remember(route.id) { mutableStateOf(false) }
    var deleting by remember(route.id) { mutableStateOf(false) }
    RunCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = backLabel()) }
            Column(Modifier.weight(1f)) {
                Text(
                    route.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    savedRunDetail(route.metres, lights, route.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Button(onClick = onRun, modifier = Modifier.fillMaxWidth()) {
            ButtonLabel(Icons.Rounded.PlayArrow, tr("Run this route", "Courir ce parcours"))
        }
        Row {
            if (pastRuns > 0) TextButton(onClick = onPastRuns) { Text(pastRunsLabel(pastRuns)) }
            TextButton(onClick = { renaming = true }) { Text(renameLabel()) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { deleting = true }) { Text(deleteLabel(), color = MaterialTheme.colorScheme.error) }
        }
    }
    if (renaming) {
        var name by rememberSaveable { mutableStateOf(route.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(tr("Rename the route", "Renommer le parcours")) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    onRename(name)
                    renaming = false
                }, enabled = name.isNotBlank()) { Text(renameLabel()) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(cancelLabel()) } }
        )
    }
    if (deleting) {
        Confirm(
            title = tr("Delete “${route.name}”?", "Supprimer « ${route.name} » ?"),
            text = tr("This route cannot be recovered.", "Ce parcours ne pourra pas être retrouvé."),
            onConfirm = {
                deleting = false
                onDelete()
            },
            onDismiss = { deleting = false }
        )
    }
}

@Composable
fun RunCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    FloatingPanel(modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

@Composable
fun Stat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun Note(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** What a button of a panel shows: an icon, then what it does. */
@Composable
fun ButtonLabel(icon: ImageVector, text: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
    Text(text)
}

@Composable
fun Confirm(title: String, text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(deleteLabel()) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(cancelLabel()) } }
    )
}

fun resumeLabel() = tr("Resume", "Reprendre")

private fun renameLabel() = tr("Rename", "Renommer")
