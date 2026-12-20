package com.mobilecomputing.manual_data_logger.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import java.text.SimpleDateFormat
import java.util.*

private val RED = Color(0xFFC62828)
private val GREEN = Color(0xFF2E7D32)

/**
 * One card per physical light, with its states as a list inside. Touching a light or a state shows it on the map.
 *
 * @param focusId the light to bring into view with its states open, when coming back from it
 */
@Composable
fun LightsList(
    viewModel: TrafficLightViewModel,
    focusId: String?,
    onBack: () -> Unit,
    onShowLight: (crossingId: String) -> Unit,
    onShowPoint: (TrafficLightPoint) -> Unit
) {
    val log by viewModel.lightLog.collectAsState()
    val cycles by viewModel.cycles.collectAsState()
    val isEmpty = log.lights.isEmpty() && log.unassigned.isEmpty()
    val listState = rememberLazyListState()

    // Back from a light: scroll once to it, whose card opens itself.
    var scrolledTo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focusId, log.lights) {
        val index = log.lights.indexOfFirst { it.crossing.id == focusId }
        if (index >= 0 && scrolledTo != focusId) {
            listState.scrollToItem(index + 1) // after the title
            scrolledTo = focusId
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "title") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Revenir aux réglages")
                }
                Text(
                    "Feux enregistrés (${log.lights.size})",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (isEmpty) {
            item(key = "empty") {
                Text(
                    "Aucun feu enregistré pour le moment.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        items(log.lights, key = { "light-${it.number}" }) { light ->
            LightCard(
                light,
                cycles?.get(light.crossing.id),
                viewModel,
                focused = light.crossing.id == focusId,
                onShowLight = { onShowLight(light.crossing.id) },
                onShowPoint = onShowPoint
            )
        }
        if (log.unassigned.isNotEmpty()) {
            item(key = "unassigned") {
                UnassignedCard(log.unassigned, onShowPoint = onShowPoint, onDelete = viewModel::deletePoint)
            }
        }
        if (!isEmpty) {
            item(key = "delete") { DeleteLightsButton(viewModel::deleteAllEntries, Modifier.padding(top = 8.dp)) }
        }
    }
}

/** Last in the list and in the settings, away from what is tapped often, and asked again before. */
@Composable
fun DeleteLightsButton(onDelete: () -> Unit, modifier: Modifier = Modifier) {
    var confirming by remember { mutableStateOf(false) }
    val red = MaterialTheme.colorScheme.error
    OutlinedButton(
        onClick = { confirming = true },
        modifier = modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = red),
        border = BorderStroke(1.dp, red)
    ) { Text("Supprimer la liste des feux") }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Supprimer la liste des feux ?") },
            text = { Text("Tous les états saisis et déduits seront effacés. Les feux gardent leur numéro.") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete()
                    confirming = false
                }) { Text("Supprimer", color = red) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text("Annuler") }
            }
        )
    }
}

@Composable
private fun LightCard(
    light: LoggedLight,
    cycle: LightCycle?,
    viewModel: TrafficLightViewModel,
    focused: Boolean,
    onShowLight: () -> Unit,
    onShowPoint: (TrafficLightPoint) -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(focused) }
    val uncertain = light.crossing.signal == SignalStatus.NEAR

    LogCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onShowLight)
                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    lightName(light.number),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                val count = light.entries.size
                Detail(
                    "Axe ${light.crossing.axisLabel()} · $count ${if (count > 1) "états" else "état"} · " +
                        formatShortDateTime(light.latest.datetime)
                )
            }
            StateBadge(light.latest)
            IconButton(onClick = { expanded = !expanded }) {
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Réduire" else "Voir les états"
                )
            }
        }
        if (uncertain) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
                Detail("Feu probable : la carte n'en est pas sûre.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { viewModel.setHasSignal(light.crossing, true) }) { Text("Il y a un feu") }
                    TextButton(onClick = { viewModel.setHasSignal(light.crossing, false) }) { Text("Pas de feu") }
                }
            }
        }
        if (expanded) {
            light.byPattern(cycle?.patterns.orEmpty()).forEach { (pattern, entries) ->
                HorizontalDivider()
                pattern?.let { PatternHeader(it) }
                EntryRows(
                    entries,
                    light.crossing,
                    onClick = { entry -> if (entry is LightEntry.Tapped) onShowPoint(entry.point) else onShowLight() },
                    onDelete = { entry ->
                        when (entry) {
                            is LightEntry.Tapped -> viewModel.deletePoint(entry.point)
                            is LightEntry.Inferred -> viewModel.deleteInferredGreen(entry.green)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun PatternHeader(pattern: CyclePattern) {
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(pattern.origin(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Detail(pattern.summary())
    }
}

@Composable
private fun UnassignedCard(
    points: List<TrafficLightPoint>,
    onShowPoint: (TrafficLightPoint) -> Unit,
    onDelete: (TrafficLightPoint) -> Unit
) {
    LogCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "Sans feu identifié (${points.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Detail("Touchez un état pour le voir sur la carte et choisir son feu.")
        }
        HorizontalDivider()
        EntryRows(
            points.map { LightEntry.Tapped(it) },
            crossing = null,
            onClick = { onShowPoint((it as LightEntry.Tapped).point) },
            onDelete = { onDelete((it as LightEntry.Tapped).point) }
        )
    }
}

/** One line per entry, under the day it was logged on. */
@Composable
private fun EntryRows(
    entries: List<LightEntry>,
    crossing: Crossing?,
    onClick: (LightEntry) -> Unit,
    onDelete: (LightEntry) -> Unit
) {
    Column(Modifier.padding(bottom = 4.dp)) {
        entries.groupBy { formatDay(it.datetime) }.forEach { (day, onDay) ->
            Text(
                day,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 2.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            onDay.forEach { entry ->
                EntryRow(
                    entry,
                    crossing,
                    onClick = { onClick(entry) },
                    onDelete = { onDelete(entry) }
                )
            }
        }
    }
}

@Composable
private fun EntryRow(entry: LightEntry, crossing: Crossing?, onClick: (() -> Unit)?, onDelete: () -> Unit) {
    val contradicted = entry is LightEntry.Inferred && entry.contradicted
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier
                .weight(1f)
                .alpha(if (contradicted) 0.5f else 1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                formatTime(entry.datetime),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
            )
            StateBadge(entry)
            val direction = entry.direction?.let { crossing?.directionLabel(it) }
            Detail(listOfNotNull(entry.sourceLabel(), direction, entry.detail()).joinToString(" · "))
        }
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Rounded.Delete,
                contentDescription = "Supprimer",
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
fun AssignDialog(
    point: TrafficLightPoint,
    crossings: List<Crossing>,
    numbers: Map<String, Long>,
    onPick: (Crossing) -> Unit,
    onDismiss: () -> Unit
) {
    val choices = remember(point, crossings) {
        assignChoices(point, crossings).filter { it.first.id != point.crossingId }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (point.crossingId == null) "Quel feu ?" else "Déplacer vers un autre feu") },
        text = {
            if (choices.isEmpty()) {
                Text(
                    if (point.latitude == 0.0 && point.longitude == 0.0) "La position de cet état est inconnue."
                    else "Aucun autre feu à proximité."
                )
            } else {
                LazyColumn {
                    items(choices, key = { it.first.id }) { (crossing, metres) ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(crossing) }
                                .padding(vertical = 12.dp)
                        ) {
                            Text(
                                numbers[crossing.id]?.let(::lightName) ?: "Nouveau feu",
                                fontWeight = FontWeight.Bold
                            )
                            Detail("Axe ${crossing.axisLabel()} · à ${formatDistance(metres)}")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Annuler") } }
    )
}

@Composable
private fun LogCard(content: @Composable ColumnScope.() -> Unit) = Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    content = content
)

/** The state in its colour. A light seen to turn green shows both colours, in order. */
@Composable
fun StateBadge(entry: LightEntry) {
    val turnedGreen = entry is LightEntry.Inferred && entry.turnedGreen
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .clearAndSetSemantics { contentDescription = entry.stateLabel() }
    ) {
        when {
            turnedGreen -> {
                BadgePart("Rouge", RED)
                BadgePart("Vert", GREEN)
            }
            entry.isRed -> BadgePart("Rouge", RED)
            else -> BadgePart("Vert", GREEN)
        }
    }
}

@Composable
private fun BadgePart(text: String, color: Color) = Text(
    text = text,
    modifier = Modifier
        .background(color.copy(alpha = 0.18f))
        .padding(horizontal = 6.dp, vertical = 2.dp),
    color = color,
    fontWeight = FontWeight.Bold,
    style = MaterialTheme.typography.labelMedium
)

@Composable
fun Detail(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

private fun LightEntry.detail(): String? = when (this) {
    is LightEntry.Tapped -> point.counterValue?.let { "compteur $it" }
    is LightEntry.Inferred -> {
        val end = formatTime(green.endDatetime)
        val what = if (turnedGreen) "attente ${green.waitDurationMs / 1000}\u00A0s, vert ≥ $end" else "traversée → $end"
        if (contradicted) "$what · contredit : traversée au rouge ?" else what
    }
}

private fun formatTime(millis: Long): String = SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(Date(millis))

private fun formatDay(millis: Long): String =
    SimpleDateFormat("EEEE d MMMM yyyy", Locale.FRANCE).format(Date(millis)).replaceFirstChar { it.uppercase() }

private fun formatShortDateTime(millis: Long): String =
    SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE).format(Date(millis))

fun formatDateTime(millis: Long): String =
    SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.FRANCE).format(Date(millis))

/** A state the user logged, shown on the map where they were: its light can be changed, or it can be deleted. */
@Composable
fun PointPanel(
    point: TrafficLightPoint,
    viewModel: TrafficLightViewModel,
    onBack: () -> Unit
) {
    val crossings by viewModel.crossings.collectAsState()
    val log by viewModel.lightLog.collectAsState()
    var assigning by remember { mutableStateOf(false) }
    val crossing = crossings.find { it.id == point.crossingId }
    val entry = LightEntry.Tapped(point)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Revenir à la liste")
            }
            Text(formatTime(point.datetime), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            StateBadge(entry)
        }
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                crossing?.let { c -> listOfNotNull(log.numbers[c.id]?.let(::lightName), "axe ${c.axisLabel()}").joinToString(" · ") }
                    ?: "Sans feu identifié",
                style = MaterialTheme.typography.bodyMedium
            )
            Detail(
                listOfNotNull(
                    formatDay(point.datetime),
                    "compteur ${point.counterValue ?: "non saisi"}",
                    point.locationAccuracy?.let { "position à ${it.toInt()}\u00A0m près" }
                ).joinToString(" · ")
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { assigning = true }) {
                    Text(if (crossing == null) "Choisir son feu" else "Changer de feu")
                }
                TextButton(onClick = {
                    viewModel.deletePoint(point)
                    onBack()
                }) { Text("Supprimer", color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    if (assigning) {
        AssignDialog(
            point = point,
            crossings = crossings,
            numbers = log.numbers,
            onPick = {
                viewModel.assignPoint(point, it)
                assigning = false
            },
            onDismiss = { assigning = false }
        )
    }
}
