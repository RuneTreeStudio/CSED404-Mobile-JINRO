package com.mobilecomputing.manual_data_logger.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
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

@Composable
fun SensingScreen(viewModel: TrafficLightViewModel, routeViewModel: RouteViewModel = viewModel()) {
    val state by viewModel.sensing.collectAsState()
    if (state.running) SessionScreen(state, viewModel, routeViewModel) else StartScreen(viewModel)
}

@OptIn(ExperimentalPermissionsApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun StartScreen(viewModel: TrafficLightViewModel) {
    val permissions = rememberMultiplePermissionsState(SESSION_PERMISSIONS) { results ->
        if (results[Manifest.permission.ACCESS_FINE_LOCATION] == true) viewModel.startSensing()
    }
    val locationGranted = permissions.permissions
        .first { it.permission == Manifest.permission.ACCESS_FINE_LOCATION }.status.isGranted

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Suivi automatique", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                "Le suivi repère le passage piéton où vous êtes et celui vers lequel vous allez, " +
                    "même écran éteint. Il s'arrête quand vous le décidez."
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
                    .height(64.dp)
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

@Composable
private fun SessionScreen(state: SensingState, viewModel: TrafficLightViewModel, routeViewModel: RouteViewModel) {
    val route by routeViewModel.state.collectAsState()
    val crossings by viewModel.crossings.collectAsState()
    val entry by viewModel.lastEntry.collectAsState()
    var askedId by remember { mutableStateOf<String?>(null) }
    val asked = crossings.find { it.id == askedId && !it.hasSignal && state.isWithinReach(it) }
    // Once answered or left behind, the question must not come back by itself.
    LaunchedEffect(asked == null) { if (asked == null) askedId = null }

    LifecycleStartEffect(Unit) {
        viewModel.setSensingWatched(true)
        onStopOrDispose { viewModel.setSensingWatched(false) }
    }
    // The map gives up space to the panel rather than going under it, so the user stays in view.
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            SensingMap(
                state = state,
                compass = viewModel.compass,
                crossings = crossings,
                asked = asked,
                onTap = { tap ->
                    when (tap) {
                        is MapTap.Ask -> askedId = tap.crossing.id
                        is MapTap.Pick -> {
                            askedId = null
                            viewModel.pickCrossing(tap.candidate)
                        }
                    }
                },
                route = route,
                onPlace = routeViewModel::addPoint,
                entry = entry,
                onEntryTap = viewModel::tapForEntry,
                onMoveEnd = viewModel::moveDraftEnd,
                modifier = Modifier.fillMaxSize()
            )
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                horizontalAlignment = Alignment.End
            ) {
                FilledTonalButton(onClick = viewModel::stopSensing) { Text("Arrêter") }
                if (!route.choosing) FilledTonalButton(onClick = routeViewModel::choose) { Text("Parcours") }
            }
        }
        if (route.choosing) RoutePanel(route, routeViewModel)
        else {
            RouteProgressBar(route, onClose = routeViewModel::clear)
            val shown = entry
            if (shown != null) EntryCard(shown, state, viewModel)
            else EntryPanel(state, viewModel, asked, onCancelAsked = { askedId = null })
        }
    }
}

/** What the session is about, opening on tap to record the light. */
@Composable
private fun EntryPanel(
    state: SensingState,
    viewModel: TrafficLightViewModel,
    asked: Crossing?,
    onCancelAsked: () -> Unit
) {
    val lightLog by viewModel.lightLog.collectAsState()
    val counterValue by viewModel.counterValue.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = open) { open = false }

    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Column {
            Banner(
                state = state,
                detail = state.detail(lightLog.numbers),
                pendingCounter = counterValue,
                open = open,
                onClick = { open = !open }
            )
            if (asked != null) {
                AskedQuestion(
                    onConfirm = { viewModel.setHasSignal(asked, true) },
                    onCancel = onCancelAsked
                )
            } else {
                Question(state, viewModel)
            }
            AnimatedVisibility(open) {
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
                    EntryPad(counterValue, viewModel, onSubmitted = { open = false })
                }
            }
        }
    }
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
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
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
    if (match is Match.Ambiguous) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            match.candidates.forEachIndexed { i, candidate ->
                SuggestionChip(
                    onClick = { viewModel.pickCrossing(candidate) },
                    label = { Text("${i + 1} · ${candidate.label(fix)}") }
                )
            }
        }
    } else if (mode is Mode.Unmapped) {
        OutlinedButton(
            onClick = viewModel::confirmCrossingHere,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
        ) { Text("Il y a un feu ici") }
    }
}
