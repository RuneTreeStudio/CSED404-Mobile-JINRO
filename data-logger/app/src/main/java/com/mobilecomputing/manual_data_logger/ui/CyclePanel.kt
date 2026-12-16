package com.mobilecomputing.manual_data_logger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.LightCycle

private const val MAX_ENTRIES = 5

/** Everything known about one light: what it should show now, how sure that is, and why. */
@Composable
fun CyclePanel(
    light: MapLight,
    cycle: LightCycle?,
    forecast: Forecast,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(top = 12.dp)) {
                    Text(
                        "${light.logged?.let { lightName(it.number) } ?: "Feu"} · ${light.crossing.axisLabel()}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        forecast.headline(),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(onClose) { Icon(Icons.Rounded.Close, contentDescription = "Fermer") }
            }
            if (forecast is Forecast.Known) {
                Section("Fiabilité : ${percent(forecast.reliability)}", forecast.reasons())
            }
            cycle?.patterns?.forEach { pattern ->
                val current = if (cycle.patterns.size > 1 && pattern == forecast.pattern) " (utilisé maintenant)" else ""
                Section(pattern.origin() + current, listOf(pattern.summary()))
            }
            forecast.advice()?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

            val entries = light.logged?.entries.orEmpty()
            val hidden = entries.size - MAX_ENTRIES
            Section(
                "Vos derniers relevés",
                if (entries.isEmpty()) listOf("Aucun sur ce téléphone : ce cycle vient des relevés partagés.")
                else entries.take(MAX_ENTRIES).map { it.line() } +
                    listOfNotNull("… et $hidden de plus".takeIf { hidden > 0 })
            )
        }
    }
}

@Composable
private fun Section(title: String, lines: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** One log on one line. */
fun LightEntry.line() = "${formatDateTime(datetime)} : ${stateLabel()} (${sourceLabel().lowercase()})"
