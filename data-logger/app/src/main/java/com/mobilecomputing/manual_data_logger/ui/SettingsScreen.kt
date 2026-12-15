package com.mobilecomputing.manual_data_logger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import com.mobilecomputing.manual_data_logger.data.cloud.LastSync
import com.mobilecomputing.manual_data_logger.data.cloud.PendingEvent
import kotlin.math.abs

private val TapRed = Color(0xFFC62828)
private val TapGreen = Color(0xFF2E7D32)

/** Settings: the cloud upload (automatic once a day, or by hand) and the rows still waiting to be uploaded. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel = viewModel()) {
    val pending by viewModel.pending.collectAsState()
    val lastSync by viewModel.lastSync.collectAsState()
    val deviceId by viewModel.deviceId.collectAsState()
    val sending by viewModel.sending.collectAsState()
    val message by viewModel.message.collectAsState()
    var deleting by remember { mutableStateOf<PendingEvent?>(null) }

    Scaffold(topBar = { TopAppBar(title = { Text("Réglages") }) }) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                CloudCard(
                    configured = viewModel.configured,
                    sendableCount = pending.count { it.sendable },
                    lastSync = lastSync,
                    deviceId = deviceId,
                    sending = sending,
                    message = message,
                    onSend = viewModel::sendNow
                )
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Données non envoyées (${pending.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Supprimer une ligne l'efface du téléphone : le cloud ne la recevra jamais.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (pending.isEmpty()) {
                item { Text("Tout a été envoyé.", style = MaterialTheme.typography.bodyMedium) }
            }
            items(pending, key = { it.key }) { item ->
                PendingRow(item, onDelete = { deleting = item })
            }
        }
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

@Composable
private fun CloudCard(
    configured: Boolean,
    sendableCount: Int,
    lastSync: LastSync?,
    deviceId: String?,
    sending: Boolean,
    message: String?,
    onSend: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Envoi vers le cloud",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            if (!configured) {
                Text(
                    "Le cloud n'est pas configuré dans cette version (CLOUD_URL et CLOUD_API_KEY manquent dans local.properties). " +
                        "Les données restent sur le téléphone.",
                    style = MaterialTheme.typography.bodyMedium
                )
                return@Column
            }
            Text(
                "Envoi automatique : environ une fois par jour, avec une connexion réseau.",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(lastSyncText(lastSync), style = MaterialTheme.typography.bodyMedium)
            Text("En attente d'envoi : $sendableCount", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onSend, enabled = !sending) {
                if (sending) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Envoi en cours…")
                } else {
                    Text("Envoyer maintenant")
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            deviceId?.let { id ->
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

private fun lastSyncText(last: LastSync?): String {
    if (last == null) return "Dernier envoi : aucun pour l'instant"
    val at = formatDateTime(last.atMs)
    return when (last.kind) {
        LastSync.Kind.OK -> "Dernier envoi : $at (${last.value} événement(s))"
        LastSync.Kind.CLOCK_SKEW ->
            "Dernier essai : $at, refusé car l'horloge du téléphone est décalée de ${abs(last.value) / 1000} s"
        LastSync.Kind.OFFLINE -> "Dernier essai : $at, échec (réseau ou serveur)"
    }
}
