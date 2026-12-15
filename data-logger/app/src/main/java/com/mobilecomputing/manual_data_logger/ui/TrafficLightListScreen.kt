package com.mobilecomputing.manual_data_logger.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import java.text.SimpleDateFormat
import java.util.*

private val RED = Color(0xFFC62828)
private val GREEN = Color(0xFF2E7D32)

/** One card per physical light, with its states as a list inside. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrafficLightListScreen(
    viewModel: TrafficLightViewModel,
    focusId: String? = null
) {
    val log by viewModel.lightLog.collectAsState()
    val crossings by viewModel.crossings.collectAsState()
    val cycles by viewModel.cycles.collectAsState()
    var assigning by remember { mutableStateOf<TrafficLightPoint?>(null) }
    var confirmingDelete by remember { mutableStateOf(false) }
    val isEmpty = log.lights.isEmpty() && log.unassigned.isEmpty()
    val listState = rememberLazyListState()

    // Opened from the map: scroll once to that light, whose card opens itself.
    var scrolledTo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focusId, log.lights) {
        val index = log.lights.indexOfFirst { it.crossing.id == focusId }
        if (index >= 0 && scrolledTo != focusId) {
            listState.scrollToItem(index)
            scrolledTo = focusId
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Feux enregistrés (${log.lights.size})", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                actions = {
                    if (!isEmpty) {
                        IconButton(onClick = { confirmingDelete = true }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Tout supprimer")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        if (isEmpty) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Aucun feu enregistré pour le moment.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(log.lights, key = { "light-${it.number}" }) { light ->
                    LightCard(
                        light,
                        cycles?.get(light.crossing.id),
                        viewModel,
                        focused = light.crossing.id == focusId,
                        onMove = { assigning = it }
                    )
                }
                if (log.unassigned.isNotEmpty()) {
                    item(key = "unassigned") {
                        UnassignedCard(
                            log.unassigned,
                            onAssign = { assigning = it },
                            onDelete = viewModel::deletePoint
                        )
                    }
                }
            }
        }
    }

    assigning?.let { point ->
        AssignDialog(
            point = point,
            crossings = crossings,
            numbers = log.numbers,
            onPick = {
                viewModel.assignPoint(point, it)
                assigning = null
            },
            onDismiss = { assigning = null }
        )
    }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Tout supprimer ?") },
            text = { Text("Tous les états saisis et déduits seront effacés. Les feux gardent leur numéro.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteAllEntries()
                    confirmingDelete = false
                }) { Text("Supprimer") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Annuler") }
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
    onMove: (TrafficLightPoint) -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(focused) }
    val uncertain = light.crossing.signal == SignalStatus.NEAR

    LogCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    lightName(light.number),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                val count = light.entries.size
                Detail("Axe ${light.crossing.axisLabel()} · $count ${if (count > 1) "états" else "état"}")
                if (!expanded) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StateBadge(light.latest)
                        Detail(formatDateTime(light.latest.datetime))
                    }
                }
            }
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Réduire" else "Voir les états"
            )
        }
        if (uncertain) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                Detail("Feu probable : la carte n'en est pas sûre.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { viewModel.setHasSignal(light.crossing, true) }) { Text("Il y a un feu") }
                    TextButton(onClick = { viewModel.setHasSignal(light.crossing, false) }) { Text("Pas de feu") }
                }
            }
        }
        if (expanded) {
            if (!cycle?.patterns.isNullOrEmpty()) {
                HorizontalDivider()
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    cycle.patterns.forEach { pattern ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(pattern.origin(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Detail(pattern.summary())
                        }
                    }
                }
            }
            light.entries.forEach { entry ->
                HorizontalDivider()
                when (entry) {
                    is LightEntry.Tapped -> EntryRow(
                        entry,
                        light.crossing,
                        onClick = { onMove(entry.point) },
                        onDelete = { viewModel.deletePoint(entry.point) }
                    )
                    is LightEntry.Inferred -> EntryRow(
                        entry,
                        light.crossing,
                        onClick = null,
                        onDelete = { viewModel.deleteInferredGreen(entry.green) }
                    )
                }
            }
        }
    }
}

@Composable
private fun UnassignedCard(
    points: List<TrafficLightPoint>,
    onAssign: (TrafficLightPoint) -> Unit,
    onDelete: (TrafficLightPoint) -> Unit
) {
    LogCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Sans feu identifié (${points.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Detail("Touchez un état pour choisir son feu.")
        }
        points.forEach { point ->
            HorizontalDivider()
            EntryRow(
                LightEntry.Tapped(point),
                crossing = null,
                onClick = { onAssign(point) },
                onDelete = { onDelete(point) }
            )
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
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            Modifier
                .weight(1f)
                .alpha(if (contradicted) 0.5f else 1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StateBadge(entry)
                Text(formatDateTime(entry.datetime), style = MaterialTheme.typography.bodyMedium)
            }
            val direction = entry.direction?.let { crossing?.directionLabel(it) }
            Detail(listOfNotNull(entry.sourceLabel(), direction, entry.detail()).joinToString(" · "))
            if (contradicted) Detail("Contredit par une saisie : traversée au rouge ?")
        }
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Rounded.Delete,
                contentDescription = "Supprimer",
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun AssignDialog(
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

@Composable
private fun StateBadge(entry: LightEntry) {
    val color = if (entry.isRed) RED else GREEN
    Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.15f)) {
        Text(
            text = entry.stateLabel(),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            color = color,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun Detail(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

private fun LightEntry.detail(): String? = when (this) {
    is LightEntry.Tapped -> point.counterValue?.let { "Compteur : $it" }
    is LightEntry.Inferred -> {
        val end = SimpleDateFormat("HH:mm:ss", Locale.FRANCE).format(Date(green.endDatetime))
        if (turnedGreen) "Après ${green.waitDurationMs / 1000} s d'attente, vert jusqu'à $end au moins"
        else "Traversée jusqu'à $end"
    }
}

fun formatDateTime(millis: Long): String =
    SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.FRANCE).format(Date(millis))
