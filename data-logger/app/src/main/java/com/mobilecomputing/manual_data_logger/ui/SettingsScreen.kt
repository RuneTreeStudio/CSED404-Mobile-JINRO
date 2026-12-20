package com.mobilecomputing.manual_data_logger.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mobilecomputing.manual_data_logger.data.cloud.PendingEvent

private val TapRed = Color(0xFFC62828)
private val TapGreen = Color(0xFF2E7D32)

/** Settings: the exchanges with the cloud, and the rows still waiting to be uploaded. */
@Composable
fun SettingsScreen(
    onOpenLights: () -> Unit,
    sensing: Boolean,
    onStopSensing: () -> Unit,
    viewModel: SettingsViewModel = viewModel()
) {
    val pending by viewModel.pending.collectAsState()
    val lastSync by viewModel.lastSync.collectAsState()
    val deviceId by viewModel.deviceId.collectAsState()
    val freshness by viewModel.freshness.collectAsState()
    val running by viewModel.running.collectAsState()
    val report by viewModel.report.collectAsState()
    var deleting by remember { mutableStateOf<PendingEvent?>(null) }

    LaunchedEffect(Unit) { viewModel.refresh() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Text("Réglages", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            HorizontalDivider(Modifier.padding(top = 16.dp, bottom = 4.dp))
        }
        item {
            ListItem(
                headlineContent = { Text("Liste des feux") },
                supportingContent = { Text("Les feux enregistrés et leurs états") },
                leadingContent = { Icon(Icons.Rounded.Traffic, contentDescription = null) },
                trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onOpenLights)
            )
            // Only while it runs: it starts again from the Suivi screen.
            if (sensing) {
                ListItem(
                    headlineContent = { Text("Arrêter le suivi") },
                    supportingContent = { Text("La position n'est plus suivie, même écran éteint") },
                    leadingContent = { Icon(Icons.Rounded.StopCircle, contentDescription = null) },
                    modifier = Modifier.clickable(onClick = onStopSensing)
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
        }
        if (viewModel.configured) {
            item {
                ActionCard(
                    "Synchroniser les cycles", freshness.downloadLabel(), CloudAction.DOWNLOAD, running,
                    viewModel::start, available = freshness.canDownload
                )
            }
            item {
                val waiting = pending.count { it.sendable }
                ActionCard(
                    "Envoyer ses logs au cloud ($waiting en attente)",
                    "${lastSyncText(lastSync)}",
                    CloudAction.SEND, running, viewModel::start
                )
            }
            item {
                ActionCard(
                    "Lancer une nouvelle estimation des cycles",
                    "Actualiser les cycles prédits avec les nouveaux logs", CloudAction.ESTIMATE, running,
                    viewModel::start
                )
            }
            item {
                ActionCard(
                    "Vérifier la dernière version", freshness.checkLabel(), CloudAction.CHECK, running, viewModel::start
                )
            }
            item {
                Text(
                    "L'envoi et la synchronisation se font aussi automatiquement, environ une fois par jour.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            item {
                Text(
                    "Le cloud n'est pas configuré dans cette version (CLOUD_URL et CLOUD_API_KEY manquent dans " +
                        "local.properties). Les données restent sur le téléphone.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        item {
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Données non envoyées (${pending.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    if (pending.isEmpty()) "Tout a été envoyé."
                    else "Supprimer une ligne l'efface du téléphone : le cloud ne la recevra jamais.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        items(pending, key = { it.key }) { item ->
            PendingRow(item, onDelete = { deleting = item })
        }
        deviceId?.let { id -> item { DeviceId(id) } }
    }

    report?.let {
        AlertDialog(
            onDismissRequest = viewModel::closeReport,
            title = { Text(it.title) },
            text = { Text(it.text) },
            confirmButton = { TextButton(onClick = viewModel::closeReport) { Text("OK") } }
        )
    }

    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Supprimer cette donnée ?") },
            text = {
                Text(
                    if (item.sendable) "Elle n'a pas encore été envoyée. La suppression est définitive."
                    else "Elle n'est pas rattachée à un carrefour et ne serait jamais envoyée. La suppression est définitive."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(item)
                    deleting = null
                }) { Text("Supprimer") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Annuler") } }
        )
    }
}

/** The whole card is the button. They all rest while one [running]. */
@Composable
private fun ActionCard(
    title: String,
    subtitle: String,
    action: CloudAction,
    running: CloudAction?,
    onStart: (CloudAction) -> Unit,
    available: Boolean = true,
) {
    Card(
        onClick = { onStart(action) },
        enabled = available && running == null,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text( // stays readable when disabled: it says why
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (running == action) {
                CircularProgressIndicator(Modifier.padding(start = 12.dp).size(24.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun DeviceId(id: String) {
    Column(Modifier.padding(top = 16.dp)) {
        Text(
            "Identifiant de l'appareil (à donner pour demander l'effacement de vos données) :",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SelectionContainer {
            Text(id, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun PendingRow(item: PendingEvent, onDelete: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    when (item.kind) {
                        PendingEvent.Kind.TAP_RED -> "Appui rouge"
                        PendingEvent.Kind.TAP_GREEN -> "Appui vert"
                        PendingEvent.Kind.CROSSING -> "Traversée déduite"
                    },
                    fontWeight = FontWeight.SemiBold,
                    color = when (item.kind) {
                        PendingEvent.Kind.TAP_RED -> TapRed
                        PendingEvent.Kind.TAP_GREEN -> TapGreen
                        PendingEvent.Kind.CROSSING -> MaterialTheme.colorScheme.onSurface
                    }
                )
                Text(formatDateTime(item.datetime), style = MaterialTheme.typography.bodyMedium)
                Text(
                    when {
                        item.crossingId == null -> "Aucun carrefour"
                        item.crossingId.startsWith("local:") -> "Carrefour créé sur ce téléphone"
                        else -> item.crossingId
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!item.sendable) {
                    Text(
                        "Non rattaché à un carrefour : ne sera jamais envoyé",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Rounded.Delete, contentDescription = "Supprimer")
            }
        }
    }
}
