package com.mobilecomputing.manual_data_logger.ui

import android.Manifest
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState

/** Records a green or red light, or asks for location first if it is not granted. */
@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun SignalButtons(
    viewModel: TrafficLightViewModel,
    onSubmitted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val permission = rememberPermissionState(Manifest.permission.ACCESS_FINE_LOCATION)
    val submit = { isRed: Boolean ->
        if (permission.status.isGranted) {
            viewModel.submitPoint(isRed)
            onSubmitted()
        } else {
            permission.launchPermissionRequest()
        }
    }

    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        SignalButton(tr("GREEN", "FEU VERT"), Color(0xFF2E7D32)) { submit(false) }
        SignalButton(tr("RED", "FEU ROUGE"), Color(0xFFC62828)) { submit(true) }
    }
}

@Composable
private fun RowScope.SignalButton(text: String, color: Color, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .weight(1f)
            .height(64.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White)
    ) {
        Text(text = text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}
