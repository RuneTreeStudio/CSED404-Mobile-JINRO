package com.mobilecomputing.manual_data_logger.ui

import android.Manifest
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import kotlin.math.roundToInt

private val SESSION_PERMISSIONS = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION) // Android 12+ ignores a request for fine alone
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS) // optional: the session also runs without it
    }
}

@OptIn(ExperimentalPermissionsApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SensingScreen(viewModel: TrafficLightViewModel) {
    val state by viewModel.sensing.collectAsState()
    val crossings by viewModel.crossings.collectAsState()
    val lightLog by viewModel.lightLog.collectAsState()
    val permissions = rememberMultiplePermissionsState(SESSION_PERMISSIONS) { results ->
        if (results[Manifest.permission.ACCESS_FINE_LOCATION] == true) viewModel.startSensing()
    }
    val locationGranted = permissions.permissions
        .first { it.permission == Manifest.permission.ACCESS_FINE_LOCATION }.status.isGranted

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Suivi automatique", fontWeight = FontWeight.Bold) },
                actions = {
                    if (state.running) TextButton(onClick = viewModel::stopSensing) { Text("Arrêter") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { innerPadding ->
        if (state.running) {
            LifecycleStartEffect(Unit) {
                viewModel.setSensingWatched(true)
                onStopOrDispose { viewModel.setSensingWatched(false) }
            }
            // Fixed shares, so the map does not jump each time the text below changes.
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                SensingMap(
                    state = state,
                    crossings = crossings,
                    onPick = viewModel::pickCrossing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
                Column(
                    modifier = Modifier
                        .weight(0.8f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) { SessionDetails(state, lightLog.numbers, viewModel) }
                SignalButtons(viewModel, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
            }
        } else {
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
}

@Composable
private fun SessionDetails(
    state: SensingState,
    lightNumbers: Map<String, Long>,
    viewModel: TrafficLightViewModel
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            state.summary(),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        ModeDetails(state, lightNumbers, viewModel)
        state.fix?.let {
            if (isStale(it)) {
                Text("Signal GPS perdu", color = MaterialTheme.colorScheme.error)
            } else {
                Text(
                    "${state.motion.label()} · GPS ±${it.accuracy.roundToInt()} m",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        if (state.inferredGreens > 0) {
            Text(
                "Traversées détectées : ${state.inferredGreens}",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun ModeDetails(
    state: SensingState,
    lightNumbers: Map<String, Long>,
    viewModel: TrafficLightViewModel
) {
    val fix = state.fix ?: return
    when (val mode = state.mode) {
        is Mode.Detecting -> when (val match = mode.match) {
            is Match.Matched -> {
                val number = lightNumbers[match.candidate.crossing.id]
                Text(listOfNotNull(number?.let(::lightName), match.candidate.label(fix)).joinToString(" · "))
                Hint("Ce n'est pas le bon ? Touchez le bon passage sur la carte.")
            }
            is Match.Ambiguous -> {
                Text("Lequel ? Touchez-le ici ou sur la carte.")
                match.candidates.forEachIndexed { i, candidate ->
                    SuggestionChip(
                        onClick = { viewModel.pickCrossing(candidate) },
                        label = { Text("${i + 1} · ${candidate.label(fix)}") }
                    )
                }
            }
            Match.None -> {
                Text("Tournez-vous vers le passage, téléphone à plat, ou touchez-le sur la carte.")
                NearestDistance(state)
            }
        }
        is Mode.Predicting -> {
            Text("À ${formatDistance(mode.distanceMetres)}, arrivée dans ${formatEta(mode.etaSeconds)}")
            Text(mode.crossing.label(mode.direction, fix))
        }
        is Mode.Unmapped -> {
            Text(
                if (mode.known != null) "La carte indique un passage sans feu ici."
                else "Placez-vous face au passage, téléphone à plat."
            )
            OutlinedButton(onClick = viewModel::confirmCrossingHere) { Text("Il y a un feu ici") }
            NearestDistance(state)
        }
        Mode.Idle -> NearestDistance(state)
    }
}

@Composable
private fun NearestDistance(state: SensingState) {
    state.nearest?.let { Hint("Passage avec feu le plus proche : ${formatDistance(it.distanceMetres)}") }
}

@Composable
private fun Hint(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

private fun formatEta(seconds: Double): String {
    val total = seconds.roundToInt()
    return if (total < 60) "$total s" else "${total / 60} min ${total % 60} s"
}
