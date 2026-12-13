package com.mobilecomputing.manual_data_logger.ui

import android.Manifest
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.mobilecomputing.manual_data_logger.sensing.Candidate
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
            if (state.running) {
                SessionCard(state, viewModel)
                SignalButtons(viewModel)
                OutlinedButton(
                    onClick = viewModel::stopSensing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                ) { Text("Arrêter le suivi") }
            } else {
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
private fun SessionCard(state: SensingState, viewModel: TrafficLightViewModel) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                state.summary(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            ModeDetails(state, viewModel)
            state.fix?.let {
                Text(
                    "${state.motion.label()} · GPS ±${it.accuracy.roundToInt()} m",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (state.inferredGreens > 0) {
                Text(
                    "Traversées détectées : ${state.inferredGreens}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.ModeDetails(state: SensingState, viewModel: TrafficLightViewModel) {
    val fix = state.fix ?: return
    when (val mode = state.mode) {
        is Mode.Detecting -> when (val match = mode.match) {
            is Match.Matched -> Text(match.candidate.label(fix))
            is Match.Ambiguous -> {
                Text("Lequel ?")
                match.candidates.forEach { candidate: Candidate ->
                    SuggestionChip(
                        onClick = { viewModel.pickCrossing(candidate) },
                        label = { Text(candidate.label(fix)) }
                    )
                }
            }
            Match.None -> Text("Tournez-vous vers le passage, téléphone à plat.")
        }
        is Mode.Predicting -> {
            Text("À ${mode.distanceMetres.roundToInt()} m, arrivée dans ${formatEta(mode.etaSeconds)}")
            Text(mode.crossing.label(mode.direction, fix))
        }
        is Mode.Unmapped -> {
            Text(
                if (mode.known != null) "La carte indique un passage sans feu ici."
                else "Placez-vous face au passage, téléphone à plat."
            )
            OutlinedButton(onClick = viewModel::confirmCrossingHere) { Text("Il y a un feu ici") }
        }
        Mode.Idle -> Unit
    }
}

private fun formatEta(seconds: Double): String {
    val total = seconds.roundToInt()
    return if (total < 60) "$total s" else "${total / 60} min ${total % 60} s"
}
