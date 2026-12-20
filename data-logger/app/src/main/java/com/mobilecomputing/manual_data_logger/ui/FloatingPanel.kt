package com.mobilecomputing.manual_data_logger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/*
 * The panels at the bottom float over the map instead of sitting on the edge of the screen: the map shows around them,
 * and its buttons rise above them. A panel where the user acts has wide corners; a status strip over it, narrower ones,
 * so that it reads as a line of status rather than one more card.
 */

val PANEL_MARGIN = 12.dp // from the edges of the screen and from the bottom bar, and between the panels and the map's buttons
val PANEL_GAP = 8.dp // between two panels, one over the other
val ACTION_PANEL = RoundedCornerShape(24.dp)
val STATUS_PANEL = RoundedCornerShape(16.dp)
private val PANEL_ELEVATION = 6.dp

/** A panel over the map. Its content is clipped to its corners. */
@Composable
fun FloatingPanel(
    modifier: Modifier = Modifier,
    shape: Shape = ACTION_PANEL,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = color,
        shadowElevation = PANEL_ELEVATION,
        content = content
    )
}

/**
 * For a button straight on the map, with no panel around it: it casts the shadow of the panels, so that it stands out
 * from any street.
 */
@Composable
fun floatingButtonElevation(): ButtonElevation = ButtonDefaults.buttonElevation(
    defaultElevation = PANEL_ELEVATION,
    pressedElevation = PANEL_ELEVATION,
    focusedElevation = PANEL_ELEVATION,
    hoveredElevation = PANEL_ELEVATION
)

/** Panels one over the other, the status first and what the user acts on at the bottom, nearest the thumb. */
@Composable
fun PanelStack(content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(PANEL_GAP), content = content)
}
