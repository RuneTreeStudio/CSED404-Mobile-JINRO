package com.mobilecomputing.manual_data_logger.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.SensingState

private val SESSION_PERMISSIONS = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION) // Android 12+ ignores a request for fine alone
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS) // optional: the session also runs without it
    }
}

/**
 * The Suivi sheet: how to start a session, then only what needs the user, so the map keeps the room. Recording a light
 * starts from the button over the map.
 *
 * @param asked the crossing without a signal the user tapped, marked "?" on the map
 * @param recording true while the user records a light seen red or green
 */
@Composable
fun SensingPanel(
    state: SensingState,
    viewModel: TrafficLightViewModel,
    routeViewModel: RouteViewModel,
    asked: Crossing?,
    onCancelAsked: () -> Unit,
    recording: Boolean,
    onCloseRecording: () -> Unit
) {
    val route by routeViewModel.state.collectAsState()
    val entry by viewModel.lastEntry.collectAsState()
    val adding by viewModel.lightToAdd.collectAsState()
    val shown = entry
    val toAdd = adding
    when {
        !state.running -> StartPanel(viewModel)
        route.choosing -> RoutePanel(route, routeViewModel)
        else -> Column {
            RouteProgressBar(route, onClose = routeViewModel::clear)
            when {
                shown != null -> EntryCard(shown, state, viewModel)
                toAdd != null -> AddLightCard(toAdd, viewModel)
                recording -> RecordPanel(state, viewModel, onCloseRecording)
                asked != null -> Prompt {
                    AskedQuestion(onConfirm = { viewModel.setHasSignal(asked, true) }, onCancel = onCancelAsked)
                }
                else -> Question(state, viewModel)
            }
        }
    }
}

/** A light the map is missing: its crossing is tapped on the map, or drawn where the user stands. */
@Composable
private fun AddLightCard(step: EntryStep, viewModel: TrafficLightViewModel) {
    BackHandler(onBack = viewModel::backFromAddingLight)
    val drawing = step is EntryStep.Drawing
    Card(
        title = if (drawing) "Placez le passage" else "Ajouter un feu manquant",
        detail = if (drawing) "Faites glisser ses deux bouts, un sur chaque trottoir."
        else "Touchez le passage qui a un feu sur la carte. S'il n'y est pas, créez-le là où vous êtes."
    ) {
        if (drawing) {
            Button(onClick = viewModel::confirmLight) { Text("Valider") }
        } else {
            OutlinedButton(onClick = viewModel::drawLight) { Text("Créer un passage ici") }
        }
        TextButton(onClick = viewModel::backFromAddingLight) { Text("Annuler") }
    }
}

/** A light seen red or green: where it goes, then its countdown if any, and its colour. */
@Composable
private fun RecordPanel(state: SensingState, viewModel: TrafficLightViewModel, onClose: () -> Unit) {
    val lightLog by viewModel.lightLog.collectAsState()
    val counterValue by viewModel.counterValue.collectAsState()
    BackHandler(onBack = onClose)
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Column {
            // Says which crossing the light goes to, so a wrong one can be changed first.
            Banner(state, state.detail(lightLog.numbers), pendingCounter = "", open = true, onClick = onClose)
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.matched?.let { matched ->
                    Text(
                        "Ce n'est pas le bon ? Touchez le bon passage sur la carte.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // Around a junction the small crossings often have none, yet the map only says "probably".
                    if (matched.crossing.signal == SignalStatus.NEAR) {
                        TextButton(onClick = { viewModel.setHasSignal(matched.crossing, false) }) {
                            Text("Pas de feu à ce passage")
                        }
                    }
                }
                EntryPad(counterValue, viewModel, onSubmitted = onClose)
            }
        }
    }
}

/** A short card for what needs the user now. */
@Composable
private fun Card(title: String, detail: String, buttons: @Composable () -> Unit) {
    Prompt {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                buttons()
            }
        }
    }
}

@Composable
private fun Prompt(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shadowElevation = 8.dp
    ) { content() }
}

/** Over the map during a session. */
/** What the session is about, in a pill over the map. */
@Composable
fun StatusPill(state: SensingState, viewModel: TrafficLightViewModel, modifier: Modifier = Modifier) {
    val lightLog by viewModel.lightLog.collectAsState()
    val lost = state.fix != null && isStale(state.fix)
    val detail = if (lost) "Signal GPS perdu" else state.detail(lightLog.numbers)
    Surface(
        modifier = modifier.widthIn(max = 320.dp),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                state.summary(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!detail.isNullOrEmpty()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (lost) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
private fun StartPanel(viewModel: TrafficLightViewModel) {
    val permissions = rememberMultiplePermissionsState(SESSION_PERMISSIONS) { results ->
        if (results[Manifest.permission.ACCESS_FINE_LOCATION] == true) viewModel.startSensing()
    }
    val locationGranted = permissions.permissions
        .first { it.permission == Manifest.permission.ACCESS_FINE_LOCATION }.status.isGranted

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Le suivi repère le passage piéton où vous êtes et celui vers lequel vous allez, " +
                    "même écran éteint. Il s'arrête quand vous le décidez.",
                style = MaterialTheme.typography.bodyMedium
            )
            if (!locationGranted) {
                Text("La position précise est nécessaire.", color = MaterialTheme.colorScheme.error)
            }
            BatteryExemption()
            Button(
                onClick = {
                    // Asks again for whatever is missing; only location is required.
                    if (permissions.allPermissionsGranted) viewModel.startSensing()
                    else permissions.launchMultiplePermissionRequest()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) { Text("Démarrer le suivi") }
        }
    }
}

/**
 * Offers to exempt the app from battery optimization until it is. Samsung phones freeze the app a
 * couple of minutes after the screen goes off otherwise, foreground service or not.
 */
@SuppressLint("BatteryLife") // sensing with the screen off is what a session is for
@Composable
private fun BatteryExemption() {
    val context = LocalContext.current
    val powerManager = remember { context.getSystemService(PowerManager::class.java) }
    var exempt by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }
    LifecycleResumeEffect(Unit) { // the answer is given in a system dialog
        exempt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }
    if (exempt) return

    Text(
        "Écran éteint, le téléphone peut interrompre le suivi après quelques minutes. " +
            "Autorisez l'application à fonctionner sans restriction de batterie."
    )
    OutlinedButton(
        onClick = {
            context.startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    "package:${context.packageName}".toUri()
                )
            )
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text("Autoriser en arrière-plan") }
}

/**
 * The light just recorded: which crossing it went to, blinking on the map, or how to give it one. Its time is kept
 * whatever the user does here.
 */
@Composable
private fun EntryCard(entry: LastEntry, state: SensingState, viewModel: TrafficLightViewModel) {
    BackHandler(onBack = viewModel::backFromEntry)
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                entry.title(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                entry.detail(state.fix),
                style = MaterialTheme.typography.bodyMedium,
                color = if (entry.problem != null) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                when (entry.step) {
                    EntryStep.Saved -> {
                        OutlinedButton(onClick = viewModel::changeEntryCrossing) { Text("Changer") }
                        Button(onClick = viewModel::dismissEntry) { Text("C'est le bon") }
                    }
                    EntryStep.Choosing -> {
                        OutlinedButton(onClick = viewModel::drawEntryCrossing) { Text("Créer un passage ici") }
                        TextButton(onClick = viewModel::backFromEntry) {
                            Text(if (entry.crossing == null) "Plus tard" else "Annuler")
                        }
                    }
                    is EntryStep.Drawing -> {
                        Button(onClick = viewModel::confirmDraft) { Text("Valider") }
                        TextButton(onClick = viewModel::backFromEntry) { Text("Annuler") }
                    }
                }
            }
        }
    }
}

/** Always two lines high, so the map above does not jump each time the text changes. */
@Composable
private fun Banner(
    state: SensingState,
    detail: String?,
    pendingCounter: String,
    open: Boolean,
    onClick: () -> Unit
) {
    val lost = state.fix != null && isStale(state.fix)
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.summary(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (lost) "Signal GPS perdu" else detail.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (lost) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // An entry left unfinished keeps its start time, so it must not be forgotten.
            if (!open && pendingCounter.isNotEmpty()) {
                Text(
                    pendingCounter,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Icon(
                if (open) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.Dialpad,
                contentDescription = if (open) "Fermer la saisie" else "Saisir un feu",
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/** About the crossing the user tapped, marked "?" on the map. */
@Composable
private fun AskedQuestion(onConfirm: () -> Unit, onCancel: () -> Unit) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(onClick = onConfirm) { Text("Il y a un feu à ce passage") }
        TextButton(onClick = onCancel) { Text("Annuler") }
    }
}

/** Shown only when the app needs the user to say where they are. */
@Composable
private fun Question(state: SensingState, viewModel: TrafficLightViewModel) {
    val fix = state.fix ?: return
    val mode = state.mode
    val match = (mode as? Mode.Detecting)?.match
    if (match is Match.Ambiguous) Prompt {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                "À quel passage êtes-vous ?",
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.titleSmall
            )
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                match.candidates.forEachIndexed { i, candidate ->
                    SuggestionChip(
                        onClick = { viewModel.pickCrossing(candidate) },
                        label = { Text("${i + 1} · ${candidate.label(fix)}") }
                    )
                }
            }
        }
    } else if (mode is Mode.Unmapped) Prompt {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Vous attendez à un feu ?", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            OutlinedButton(onClick = viewModel::confirmCrossingHere) { Text("Il y a un feu ici") }
        }
    }
}
