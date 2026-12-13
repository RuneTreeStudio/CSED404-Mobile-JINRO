package com.mobilecomputing.manual_data_logger.ui

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel

enum class AppTab(val title: String, val icon: ImageVector) {
    KEYPAD("Saisie", Icons.Rounded.Dialpad),
    SENSING("Suivi", Icons.AutoMirrored.Rounded.DirectionsWalk),
    LIST("Liste", Icons.AutoMirrored.Rounded.List),
    MAP("Carte", Icons.Rounded.Map)
}

@Composable
fun MainContainerScreen(
    viewModel: TrafficLightViewModel = viewModel()
) {
    var selectedTab by remember { mutableStateOf(AppTab.KEYPAD) }

    val context = LocalContext.current
    val uiMessage by viewModel.uiMessage.collectAsState()

    LaunchedEffect(uiMessage) {
        uiMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.clearUiMessage()
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                for (tab in AppTab.entries) {
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.title) },
                        label = { Text(tab.title) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                AppTab.KEYPAD -> TrafficLightScreen(viewModel = viewModel)
                AppTab.SENSING -> SensingScreen(viewModel = viewModel)
                AppTab.LIST -> TrafficLightListScreen(viewModel = viewModel)
                AppTab.MAP -> TrafficLightMapScreen(viewModel = viewModel)
            }
        }
    }
}
