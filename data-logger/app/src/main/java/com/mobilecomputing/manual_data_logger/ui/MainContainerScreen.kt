package com.mobilecomputing.manual_data_logger.ui

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel

enum class AppTab(val title: String, val icon: ImageVector) {
    SENSING("Suivi", Icons.AutoMirrored.Rounded.DirectionsWalk),
    LIST("Liste", Icons.AutoMirrored.Rounded.List),
    MAP("Carte", Icons.Rounded.Map),
    SETTINGS("Réglages", Icons.Rounded.Settings)
}

@Composable
fun MainContainerScreen(
    viewModel: TrafficLightViewModel = viewModel(),
) {
    var selectedTab by remember { mutableStateOf(AppTab.SENSING) }
    // Crossing id of the light the list should bring into view, set from the map.
    var listFocus by remember { mutableStateOf<String?>(null) }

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
                        onClick = {
                            selectedTab = tab
                            listFocus = null
                        },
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
                AppTab.SENSING -> SensingScreen(viewModel = viewModel)
                AppTab.LIST -> TrafficLightListScreen(
                    viewModel = viewModel,
                    focusId = listFocus
                )
                AppTab.MAP -> TrafficLightMapScreen(
                    viewModel = viewModel,
                    onOpenInList = {
                        listFocus = it
                        selectedTab = AppTab.LIST
                    }
                )
                AppTab.SETTINGS -> SettingsScreen()
            }
        }
    }
}
