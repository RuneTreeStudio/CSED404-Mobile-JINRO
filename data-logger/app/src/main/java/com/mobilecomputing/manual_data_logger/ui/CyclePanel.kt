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

/**
 * The cycle a light follows now, drawn with the logs it rests on, and a way to the rest in the list.
 *
 * @param numbers light numbers by crossing id
 */
@Composable
fun CyclePanel(
    light: LoggedLight,
    cycle: LightCycle?,
    forecast: Forecast?,
    nowMs: Long,
    numbers: Map<String, Long>,
    onClose: () -> Unit,
    onOpenInList: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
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
            // Not for an unsettled cycle: the logs would scatter and look like a fact.
            if (forecast is Forecast.Known) CycleDiagram(forecast, nowMs, numbers)
            // Only the pattern in use: when and where each was seen is in the list.
            (forecast?.pattern ?: cycle?.patterns?.singleOrNull())?.let { pattern ->
                Section(pattern.logCount(), listOf(pattern.summary()))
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
