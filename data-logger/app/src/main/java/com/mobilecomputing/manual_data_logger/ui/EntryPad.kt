package com.mobilecomputing.manual_data_logger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val CLEAR = "X"
private const val BACKSPACE = "⌫"

private val KEYS = listOf(
    listOf("1", "2", "3"),
    listOf("4", "5", "6"),
    listOf("7", "8", "9"),
    listOf(CLEAR, "0", BACKSPACE)
)

/** Enters the countdown, if there is one, then records the light as green or red. */
@Composable
fun EntryPad(
    counterValue: String,
    viewModel: TrafficLightViewModel,
    onSubmitted: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.secondaryContainer
        ) {
            Text(
                text = counterValue.ifEmpty { "--" },
                modifier = Modifier.padding(vertical = 6.dp),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
        }
        for (row in KEYS) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (key in row) {
                    Key(key, Modifier.weight(1f)) {
                        when (key) {
                            CLEAR -> viewModel.onClearClicked()
                            BACKSPACE -> viewModel.onBackspaceClicked()
                            else -> viewModel.onNumberClicked(key)
                        }
                    }
                }
            }
        }
        SignalButtons(viewModel, onSubmitted, Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun Key(text: String, modifier: Modifier, onClick: () -> Unit) {
    val corrects = text == CLEAR || text == BACKSPACE
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (corrects) colors.errorContainer else colors.surfaceContainerHighest,
            contentColor = if (corrects) colors.onErrorContainer else colors.onSurfaceVariant
        )
    ) {
        Text(text = text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
}
