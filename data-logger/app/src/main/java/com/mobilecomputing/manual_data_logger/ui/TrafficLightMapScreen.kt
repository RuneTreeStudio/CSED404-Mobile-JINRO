package com.mobilecomputing.manual_data_logger.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.at
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.data.location.LocationService
import com.mobilecomputing.manual_data_logger.sensing.Mode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.FolderOverlay
import org.osmdroid.views.overlay.Marker

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrafficLightMapScreen(
    viewModel: TrafficLightViewModel,
    onOpenInList: (crossingId: String) -> Unit
) {
    val context = LocalContext.current
    val log by viewModel.lightLog.collectAsState()
    val locationService = remember { LocationService(context) }

    val crossings by viewModel.crossings.collectAsState()
    val sensing by viewModel.sensing.collectAsState()
    val highlighted = sensing.matched?.crossing ?: (sensing.mode as? Mode.Predicting)?.crossing

    // Separate layers, so a session's updates redraw one line and not every crossing and marker.
    val crossingLayer = remember { FolderOverlay() }
    val highlightLayer = remember { FolderOverlay() }
    val markerLayer = remember { FolderOverlay() }

    val cycles by viewModel.cycles.collectAsState()
    val lights by viewModel.mapLights.collectAsState()
    var loading by remember { mutableStateOf(true) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val cycleLayer = remember { CycleOverlay(context.resources.displayMetrics.density) { selectedId = it } }
    BackHandler(enabled = selectedId != null) { selectedId = null }

    val mapView = remember {
        createMapView(context).apply {
            isTilesScaledToDpi = true
            maxZoomLevel = 21.0
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER) // over the lights; pinch works
            controller.setZoom(15.0)
            controller.setCenter(POHANG)
            overlays.addAll(
                listOf(crossingLayer, highlightLayer, markerLayer, cycleLayer, CopyrightOverlay(context))
            )
        }
    }

    // On the known light closest to the user: this map is about them.
    LaunchedEffect(Unit) {
        val here = locationService.getCurrentLocation()?.let { GeoPoint(it.latitude, it.longitude) }
        val loaded = withTimeoutOrNull(LOAD_MS) { viewModel.mapLights.first { it.isNotEmpty() } }.orEmpty()
        loading = false
        val centres = loaded.map { it.crossing.centre }
        val light = if (here == null) centres.firstOrNull() else centres.minByOrNull { it.distanceToAsDouble(here) }
        mapView.controller.setZoom(if (light != null) 18.5 else 15.0)
        mapView.controller.setCenter(light ?: here ?: POHANG)
    }

    // Only while the map is on screen: forecasts change every second.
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
    fun forecast(light: MapLight): Forecast =
        cycles?.get(light.crossing.id)?.at(now) ?: Forecast.Unknown(null)

    val selected = lights.find { it.crossing.id == selectedId }
    val toLog = remember(crossings, lights) { lightsToLog(crossings, lights) }
    val selectedToLog = toLog.find { it.id == selectedId }
    LaunchedEffect(selected?.crossing?.id, selectedToLog?.id) {
        (selected?.crossing ?: selectedToLog)?.let { mapView.controller.animateTo(it.centre) }
    }

    LaunchedEffect(toLog, selectedId) {
        cycleLayer.plain = toLog.map {
            PlainMarker(it.id, it.centre, probable = it.signal == SignalStatus.NEAR, selected = it.id == selectedId)
        }
        mapView.invalidate()
    }

    LaunchedEffect(lights, cycles, now, selectedId) {
        cycleLayer.markers = lights.map {
            CycleMarker(it.crossing.id, it.crossing.centre, forecast(it), selected = it.crossing.id == selectedId)
        }
        mapView.invalidate()
    }

    LaunchedEffect(crossings) {
        crossingLayer.items.clear()
        crossings.filter { it.hasSignal }.forEach { crossingLayer.add(crossingLine(it, 0xFF1565C0.toInt(), 8f)) }
        mapView.invalidate()
    }

    LaunchedEffect(highlighted) {
        highlightLayer.items.clear()
        highlighted?.let { highlightLayer.add(crossingLine(it, 0xFFFF8F00.toInt(), 20f)) }
        mapView.invalidate()
    }

    LaunchedEffect(log.unassigned) {
        val redDrawable = createMarkerDrawable(context, 0xFFC62828.toInt())
        val greenDrawable = createMarkerDrawable(context, 0xFF2E7D32.toInt())
        markerLayer.items.clear()
        for (point in log.unassigned) {
            val marker = Marker(mapView)
            marker.position = GeoPoint(point.latitude, point.longitude)
            marker.icon = if (point.isRed) redDrawable else greenDrawable
            marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            marker.title = "Sans feu identifié"
            marker.snippet = listOf( // osmdroid reads it as HTML
                LightEntry.Tapped(point).line(),
                "Compteur : ${point.counterValue ?: "non spécifié"}"
            ).joinToString("<br>")
            marker.setOnMarkerClickListener { m, map ->
                m.showInfoWindow()
                map.controller.animateTo(m.position)
                true
            }
            markerLayer.add(marker)
        }
        mapView.invalidate()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Carte OpenStreetMap", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { innerPadding ->
        // The map gives up space to the panel rather than going under it, so the light stays in view.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Box(Modifier.weight(1f)) {
                AndroidView(modifier = Modifier.fillMaxSize(), factory = { mapView })
                if (lights.isNotEmpty() || !loading) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(8.dp),
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                    ) {
                        Text(
                            if (lights.isNotEmpty()) CYCLE_WARNING else NO_CYCLES,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
            if (selected != null) {
                CyclePanel(
                    light = selected,
                    cycle = cycles?.get(selected.crossing.id),
                    forecast = forecast(selected),
                    nowMs = now,
                    numbers = log.numbers,
                    onClose = { selectedId = null },
                    onOpenInList = { onOpenInList(selected.crossing.id) }
                )
            } else if (selectedToLog != null) {
                LightToLogPanel(
                    selectedToLog,
                    lightToLogText(
                        logged = log.lights.any { it.crossing.id == selectedToLog.id },
                        downloaded = cycles != null
                    ),
                    onClose = { selectedId = null }
                )
            }
        }
    }
}

private const val LOAD_MS = 2_000L

private val Crossing.centre: GeoPoint
    get() = GeoPoint((latA + latB) / 2, (lonA + lonB) / 2)

private fun createMarkerDrawable(context: Context, color: Int): Drawable {
    val size = 64
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    
    val paint = Paint().apply {
        isAntiAlias = true
        this.color = color
        style = Paint.Style.FILL
    }
    val strokePaint = Paint().apply {
        isAntiAlias = true
        this.color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    
    canvas.drawCircle(size / 2f, size / 2f, size / 2f - 6f, paint)
    canvas.drawCircle(size / 2f, size / 2f, size / 2f - 6f, strokePaint)
    
    return BitmapDrawable(context.resources, bitmap)
}
