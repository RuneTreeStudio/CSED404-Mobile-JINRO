package com.mobilecomputing.manual_data_logger.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.at
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import kotlinx.coroutines.delay
import org.osmdroid.util.GeoPoint

enum class AppTab(val title: String, val icon: ImageVector) {
    SENSING("Suivi", Icons.AutoMirrored.Rounded.DirectionsWalk),
    LIGHTS("Feux", Icons.Rounded.Traffic),
    SETTINGS("Réglages", Icons.Rounded.Settings)
}

/** What the Feux sheet shows: the list, one light, or one state the user logged. */
private sealed interface Shown {
    data class Light(val crossingId: String) : Shown
    data class Point(val pointId: Long) : Shown
}

private const val DRAG_DP = 40 // further than this, a drag on the handle changes the height

/**
 * The only screen: a map of the user and the lights, with a sheet under it for the tab chosen at the bottom. The
 * map gives up space to the sheet rather than going under it, so what it shows stays in view.
 */
@Composable
fun MainContainerScreen(
    viewModel: TrafficLightViewModel = viewModel(),
    routeViewModel: RouteViewModel = viewModel()
) {
    var tab by remember { mutableStateOf(AppTab.SENSING) }
    var shown by remember { mutableStateOf<Shown?>(null) }
    var full by remember { mutableStateOf(false) }
    // The light the list should bring into view, when coming back from it.
    var listFocus by remember { mutableStateOf<String?>(null) }
    var askedId by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val uiMessage by viewModel.uiMessage.collectAsState()
    LaunchedEffect(uiMessage) {
        uiMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.clearUiMessage()
        }
    }
    LifecycleStartEffect(Unit) {
        viewModel.setSensingWatched(true)
        onStopOrDispose { viewModel.setSensingWatched(false) }
    }

    val state by viewModel.sensing.collectAsState()
    val route by routeViewModel.state.collectAsState()
    val crossings by viewModel.crossings.collectAsState()
    val entry by viewModel.lastEntry.collectAsState()
    val log by viewModel.lightLog.collectAsState()
    val cycles by viewModel.cycles.collectAsState()
    val mapLights by viewModel.mapLights.collectAsState()

    val asked = crossings.find { it.id == askedId && !it.hasSignal && state.isWithinReach(it) }
    // Once answered or left behind, the question must not come back by itself.
    LaunchedEffect(asked == null) { if (asked == null) askedId = null }

    // Forecasts change every second, but only while the app is on screen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableLongStateOf(GpsClock.nowMs()) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = GpsClock.nowMs()
                delay(1_000 - now % 1_000)
            }
        }
    }
    fun forecast(light: MapLight): Forecast = cycles?.get(light.crossing.id)?.at(now) ?: Forecast.Unknown(null)

    val shownLightId = (shown as? Shown.Light)?.crossingId
    val shownPoint = (shown as? Shown.Point)?.let { s -> log.points().find { it.id == s.pointId } }
    // A state deleted from its own sheet is gone: back to the list.
    LaunchedEffect(shown, shownPoint) { if (shown is Shown.Point && shownPoint == null) shown = null }

    val toLog = remember(crossings, mapLights) { lightsToLog(crossings, mapLights) }
    val marks = LightMarks(
        cycles = mapLights.map {
            CycleMarker(it.crossing.id, it.crossing.centre, forecast(it), selected = it.crossing.id == shownLightId)
        },
        toLog = toLog.map {
            PlainMarker(it.id, it.centre, probable = it.signal == SignalStatus.NEAR, selected = it.id == shownLightId)
        }
    )
    val focus = remember(shownLightId, shownPoint?.id) {
        shownPoint?.let { MapFocus(it.latitude, it.longitude) }
            ?: crossings.find { it.id == shownLightId }?.centre?.let { MapFocus(it.latitude, it.longitude) }
    }

    fun open(next: AppTab) {
        if (next == tab && next != AppTab.SENSING) {
            tab = AppTab.SENSING // the same button again puts the sheet away
        } else {
            tab = next
            full = false
        }
        shown = null
        listFocus = null
    }
    fun back() {
        when {
            shown != null -> {
                listFocus = shownLightId
                shown = null
            }
            full -> full = false
            else -> tab = AppTab.SENSING
        }
    }
    BackHandler(enabled = tab != AppTab.SENSING) { back() }

    Scaffold(
        bottomBar = {
            NavigationBar {
                for (item in AppTab.entries) {
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { open(item) },
                        icon = { Icon(item.icon, contentDescription = item.title) },
                        label = { Text(item.title) }
                    )
                }
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val sheetHeight by animateDpAsState(if (full) maxHeight * 0.85f else maxHeight * 0.5f, label = "sheet")
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    SensingMap(
                        state = state,
                        compass = viewModel.compass,
                        crossings = crossings,
                        asked = asked,
                        onTap = { tap ->
                            when (tap) {
                                is MapTap.Ask -> askedId = tap.crossing.id
                                is MapTap.Pick -> {
                                    askedId = null
                                    viewModel.pickCrossing(tap.candidate)
                                }
                                is MapTap.Open -> {
                                    tab = AppTab.LIGHTS
                                    shown = Shown.Light(tap.crossing.id)
                                    full = false
                                }
                            }
                        },
                        route = route,
                        onPlace = routeViewModel::addPoint,
                        entry = entry,
                        onEntryTap = viewModel::tapForEntry,
                        onMoveEnd = viewModel::moveDraftEnd,
                        picking = tab == AppTab.SENSING,
                        lights = marks,
                        onLightTap = { id ->
                            tab = AppTab.LIGHTS
                            shown = Shown.Light(id)
                            full = false
                        },
                        points = PointMarks(log.unassigned, shownPoint),
                        focus = focus,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (tab == AppTab.SENSING && state.running) {
                        SessionButtons(
                            viewModel,
                            routeViewModel,
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                        )
                    }
                    if (tab == AppTab.LIGHTS) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(8.dp),
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                        ) {
                            Text(
                                if (mapLights.isNotEmpty()) CYCLE_WARNING else NO_CYCLES,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
                when (tab) {
                    AppTab.SENSING -> SensingPanel(state, viewModel, routeViewModel, asked) { askedId = null }
                    else -> Sheet(
                        height = sheetHeight,
                        onUp = { full = true },
                        onDown = { if (full) full = false else back() }
                    ) {
                        if (tab == AppTab.SETTINGS) {
                            SettingsScreen()
                        } else {
                            val light = mapLights.find { it.crossing.id == shownLightId }
                            val toLogShown = toLog.find { it.id == shownLightId }
                            when {
                                shownPoint != null -> PointPanel(shownPoint, viewModel, onBack = ::back)
                                light != null -> CyclePanel(
                                    light = light,
                                    cycle = cycles?.get(light.crossing.id),
                                    forecast = forecast(light),
                                    nowMs = now,
                                    numbers = log.numbers,
                                    onClose = ::back,
                                    onOpenInList = ::back
                                )
                                toLogShown != null -> LightToLogPanel(
                                    toLogShown,
                                    lightToLogText(
                                        logged = log.lights.any { it.crossing.id == toLogShown.id },
                                        downloaded = cycles != null
                                    ),
                                    onClose = ::back
                                )
                                else -> LightsList(
                                    viewModel,
                                    focusId = listFocus,
                                    onShowLight = { shown = Shown.Light(it) },
                                    onShowPoint = { shown = Shown.Point(it.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A sheet of two heights: pulled up, it grows; pulled down, it shrinks, then goes away. */
@Composable
private fun Sheet(
    height: androidx.compose.ui.unit.Dp,
    onUp: () -> Unit,
    onDown: () -> Unit,
    content: @Composable () -> Unit
) {
    val threshold = with(LocalDensity.current) { DRAG_DP.dp.toPx() }
    var dragged by remember { mutableFloatStateOf(0f) }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(height),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shadowElevation = 8.dp,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onUp)
                    .draggable(
                        rememberDraggableState { dragged += it },
                        Orientation.Vertical,
                        onDragStarted = { dragged = 0f },
                        onDragStopped = {
                            if (dragged < -threshold) onUp() else if (dragged > threshold) onDown()
                        }
                    )
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .size(32.dp, 4.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp))
                )
            }
            Box(Modifier.weight(1f)) { content() }
        }
    }
}

/** Every state the user tapped, with or without a light. */
private fun LightLog.points(): List<TrafficLightPoint> =
    unassigned + lights.flatMap { light -> light.entries.mapNotNull { (it as? LightEntry.Tapped)?.point } }

val com.mobilecomputing.manual_data_logger.data.db.Crossing.centre: GeoPoint
    get() = GeoPoint((latA + latB) / 2, (lonA + lonB) / 2)
