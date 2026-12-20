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
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = tr(
                        "Back to settings",
                        "Revenir aux réglages"
                    ))
                }
                Text(
                    tr("Recorded lights (${log.lights.size})", "Feux enregistrés (${log.lights.size})"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (isEmpty) {
            item(key = "empty") {
                Text(
                    tr("No lights recorded yet.", "Aucun feu enregistré pour le moment."),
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
    ) { Text(tr("Delete the light list", "Supprimer la liste des feux")) }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(tr("Delete the light list?", "Supprimer la liste des feux ?")) },
            text = {
                Text(
                    tr(
                        "All tapped and inferred states will be erased. The lights keep their numbers.",
                        "Tous les états saisis et déduits seront effacés. Les feux gardent leur numéro."
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete()
                    confirming = false
                }) { Text(deleteLabel(), color = red) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(cancelLabel()) }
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
                Detail(
                    listOf(
                        axis(light.crossing),
                        count(light.entries.size, tr("state", "état"), tr("states", "états")),
                        formatShortDateTime(light.latest.datetime)
                    ).joinToString(" · ")
                )
            }
            StateBadge(light.latest)
            IconButton(onClick = { expanded = !expanded }) {
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) tr("Collapse", "Réduire") else tr("Show the states", "Voir les états")
                )
            }
        }
        if (uncertain) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
                Detail(likelyLight())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { viewModel.setHasSignal(light.crossing, true) }) {
                        Text(tr("There is a light", "Il y a un feu"))
                    }
                    TextButton(onClick = { viewModel.setHasSignal(light.crossing, false) }) { Text(tr(
                        "No light",
                        "Pas de feu"
                    )) }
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
                noLightIdentified() + " (${points.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Detail(tr(
                "Tap a state to see it on the map and choose its light.",
                "Touchez un état pour le voir sur la carte et choisir son feu."
            ))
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
                contentDescription = deleteLabel(),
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
        title = {
            Text(if (point.crossingId == null) tr("Which light?", "Quel feu ?") else tr("Move to another light", "Déplacer vers un autre feu"))
        },
        text = {
            if (choices.isEmpty()) {
                Text(
                    if (point.latitude == 0.0 && point.longitude == 0.0) {
                        tr("The position of this state is unknown.", "La position de cet état est inconnue.")
                    } else {
                        tr("No other light nearby.", "Aucun autre feu à proximité.")
                    }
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
                                numbers[crossing.id]?.let(::lightName) ?: tr("New light", "Nouveau feu"),
                                fontWeight = FontWeight.Bold
                            )
                            Detail(axis(crossing) + " · " + tr(
                                "${formatDistance(metres)} away",
                                "à ${formatDistance(metres)}"
                            ))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(cancelLabel()) } }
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
                BadgePart(colourName(true), RED)
                BadgePart(colourName(false), GREEN)
            }
            entry.isRed -> BadgePart(colourName(true), RED)
            else -> BadgePart(colourName(false), GREEN)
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
    is LightEntry.Tapped -> point.counterValue?.let { countdownLabel(it) }
    is LightEntry.Inferred -> {
        val end = formatTime(green.endDatetime)
        val wait = green.waitDurationMs / 1000
        val what = if (turnedGreen) tr("waited $wait\u00A0s, green ≥ $end", "attente $wait\u00A0s, vert ≥ $end")
        else tr("crossed → $end", "traversée → $end")
        if (contradicted) what + tr(" · contradicted: crossed on red?", " · contredit : traversée au rouge ?") else what
    }
}

private fun countdownLabel(value: String) = tr("countdown $value", "compteur $value")

private fun axis(crossing: Crossing) = tr("Axis", "Axe") + " ${crossing.axisLabel()}"

private fun noLightIdentified() = tr("No light identified", "Sans feu identifié")

fun likelyLight() = tr("Likely light: the map is not sure.", "Feu probable : la carte n'en est pas sûre.")

private fun formatTime(millis: Long): String = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(millis))

/** e.g. "Sunday 20 December 2026" or "Dimanche 20 décembre 2026" */
private fun formatDay(millis: Long): String =
    SimpleDateFormat("EEEE d MMMM yyyy", uiLocale).format(Date(millis)).replaceFirstChar { it.uppercase() }

/** e.g. "20 Dec 07:30" or "20/12 07:30" */
private fun formatShortDateTime(millis: Long): String =
    SimpleDateFormat(tr("d MMM HH:mm", "dd/MM HH:mm"), uiLocale).format(Date(millis))

/** e.g. "20 Dec 2026 07:30:15" or "20/12/2026 07:30:15" */
fun formatDateTime(millis: Long): String =
    SimpleDateFormat(tr("d MMM yyyy HH:mm:ss", "dd/MM/yyyy HH:mm:ss"), uiLocale).format(Date(millis))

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
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = backToListLabel())
            }
            Text(formatTime(point.datetime), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            StateBadge(entry)
        }
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                crossing?.let { c ->
                    listOfNotNull(log.numbers[c.id]?.let(::lightName), tr(
                        "axis",
                        "axe"
                    ) + " ${c.axisLabel()}").joinToString(" · ")
                } ?: noLightIdentified(),
                style = MaterialTheme.typography.bodyMedium
            )
            Detail(
                listOfNotNull(
                    formatDay(point.datetime),
                    countdownLabel(point.counterValue ?: tr("not entered", "non saisi")),
                    point.locationAccuracy?.let { tr(
                        "position within ${it.toInt()}\u00A0m",
                        "position à ${it.toInt()}\u00A0m près"
                    ) }
                ).joinToString(" · ")
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { assigning = true }) {
                    Text(if (crossing == null) tr("Choose its light", "Choisir son feu") else tr("Change light", "Changer de feu"))
                }
                TextButton(onClick = {
                    viewModel.deletePoint(point)
                    onBack()
                }) { Text(deleteLabel(), color = MaterialTheme.colorScheme.error) }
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
