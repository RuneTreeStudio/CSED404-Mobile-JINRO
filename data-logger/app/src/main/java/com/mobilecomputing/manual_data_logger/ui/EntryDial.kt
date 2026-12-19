package com.mobilecomputing.manual_data_logger.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * The button to record a light by hand, over the map like the position button. Open, it shows what can be done, each
 * with its words: a light seen red or green, or a light the map is missing.
 *
 * @param pending the countdown typed and not yet recorded: its time is kept, so it must not be forgotten
 */
@Composable
fun EntryDial(
    open: Boolean,
    pending: String,
    onToggle: () -> Unit,
    onRecord: () -> Unit,
    onAddLight: () -> Unit
) {
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AnimatedVisibility(open, enter = fadeIn() + scaleIn(transformOrigin = BOTTOM_END), exit = fadeOut() + scaleOut(transformOrigin = BOTTOM_END)) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Ajouter un feu manquant", Icons.Rounded.AddLocationAlt, onAddLight)
                Choice("Noter un feu rouge ou vert", Icons.Rounded.Dialpad, onRecord)
            }
        }
        val turn = animateFloatAsState(if (open) 45f else 0f, label = "plus")
        BadgedBox(badge = { if (pending.isNotEmpty() && !open) Badge { Text(pending) } }) {
            SmallFloatingActionButton(
                onClick = onToggle,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                Icon(
                    Icons.Rounded.Add,
                    contentDescription = if (open) "Fermer" else "Saisir un feu",
                    modifier = Modifier.graphicsLayer { rotationZ = turn.value }
                )
            }
        }
    }
}

/** To plan a new route, among the buttons over the map. */
@Composable
fun RouteButton(onClick: () -> Unit) {
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.primary
    ) { Icon(Icons.Rounded.TurnRight, contentDescription = "Nouveau parcours") }
}

/** A label to read, and a button to tap: either does it. */
@Composable
private fun Choice(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 3.dp
        ) {
            Text(
                label,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge
            )
        }
        SmallFloatingActionButton(
            onClick = onClick,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary
        ) { Icon(icon, contentDescription = null) }
    }
}

private val BOTTOM_END = androidx.compose.ui.graphics.TransformOrigin(1f, 1f)
