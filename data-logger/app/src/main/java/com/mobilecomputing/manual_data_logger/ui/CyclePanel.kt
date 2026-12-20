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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus

/**
 * The cycle a light follows now, drawn with the user's own logs, and a way to the rest in the list.
 *
 * @param numbers light numbers by crossing id
 */
@Composable
fun CyclePanel(
    light: MapLight,
    cycle: LightCycle?,
    forecast: Forecast,
    nowMs: Long,
    numbers: Map<String, Long>,
    onBack: () -> Unit,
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
                BackToList(onBack)
                Column(Modifier.weight(1f).padding(top = 12.dp)) {
                    Text(
                        "${light.logged?.let { lightName(it.number) } ?: aLight()} · ${light.crossing.axisLabel()}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    forecast.status()?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            // Not for an unsettled cycle: the logs would scatter and look like a fact.
            if (forecast is Forecast.Known) {
                val own = remember(light.logged, cycle, forecast.pattern) {
                    light.logged?.byPattern(cycle?.patterns.orEmpty())?.find { it.first == forecast.pattern }
                        ?.let { observations(it.second) }.orEmpty()
                }
                CycleDiagram(forecast, own, nowMs, numbers)
            }
            // Only the pattern in use: when and where each was seen is in the list.
            (forecast.pattern ?: cycle?.patterns?.singleOrNull())?.let { pattern ->
                Section(pattern.logCount(), listOf(pattern.summary()))
            }
            if (light.logged == null) {
                Text(
                    tr(
                        "No logs on this phone: this cycle comes from shared logs.",
                        "Aucun relevé sur ce téléphone : ce cycle vient des relevés partagés."
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

/** A light without a cycle yet, and how to get one. */
@Composable
fun LightToLogPanel(crossing: Crossing, text: String, onBack: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            BackToList(onBack)
            Column(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "${aLight()} · ${crossing.axisLabel()}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (crossing.signal == SignalStatus.NEAR) {
                    Text(likelyLight(), style = MaterialTheme.typography.bodyMedium)
                }
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** In place of the list's title, back to it. */
@Composable
private fun BackToList(onBack: () -> Unit) {
    IconButton(onBack, Modifier.padding(top = 4.dp)) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = backToListLabel())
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
fun LightEntry.line() = formatDateTime(datetime) + tr(": ", " : ") + "${stateLabel()} (${sourceLabel().lowercase()})"

/** A light that has no number yet. */
private fun aLight() = tr("Light", "Feu")
