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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.LightCycle

/** What is known about one light's cycle, with a way to its logs in the list. */
@Composable
fun CyclePanel(
    light: LoggedLight,
    cycle: LightCycle?,
    forecast: Forecast?,
    onClose: () -> Unit,
    onOpenInList: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(top = 12.dp)) {
                    Text(
                        "${lightName(light.number)} · ${light.crossing.axisLabel()}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    forecast.status()?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
                IconButton(onClose) { Icon(Icons.Rounded.Close, contentDescription = "Fermer") }
            }
            cycle?.patterns?.forEach { pattern ->
                val current = if (cycle.patterns.size > 1 && pattern == forecast?.pattern) " (utilisé maintenant)" else ""
                Section(pattern.origin() + current, listOf(pattern.summary()))
            }
            TextButton(onClick = onOpenInList, modifier = Modifier.align(Alignment.End)) {
                Text("Voir dans la liste")
            }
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
