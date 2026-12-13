package com.mobilecomputing.manual_data_logger.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.location.LocationService
import com.mobilecomputing.manual_data_logger.sensing.Mode
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.FolderOverlay
import org.osmdroid.views.overlay.Marker

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrafficLightMapScreen(
    viewModel: TrafficLightViewModel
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

    val mapView = remember {
        createMapView(context).apply {
            controller.setZoom(15.0)
            overlays.addAll(
                listOf(crossingLayer, highlightLayer, markerLayer, CopyrightOverlay(context))
            )
        }
    }

    LaunchedEffect(Unit) {
        val loc = locationService.getCurrentLocation()
        val center = when {
            loc != null -> GeoPoint(loc.latitude, loc.longitude)
            log.lights.isNotEmpty() -> log.lights.first().crossing.centre
            else -> GeoPoint(48.8566, 2.3522)
        }
        mapView.controller.setCenter(center)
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

    LaunchedEffect(log) {
        val redDrawable = createMarkerDrawable(context, 0xFFC62828.toInt())
        val greenDrawable = createMarkerDrawable(context, 0xFF2E7D32.toInt())
        markerLayer.items.clear()

        fun addMarker(position: GeoPoint, isRed: Boolean, title: String, lines: List<String>) {
            val marker = Marker(mapView)
            marker.position = position
            marker.icon = if (isRed) redDrawable else greenDrawable
            marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            marker.title = title
            marker.snippet = lines.joinToString("<br>") // osmdroid reads it as HTML
            marker.setOnMarkerClickListener { m, map ->
                m.showInfoWindow()
                map.controller.animateTo(m.position)
                true
            }
            markerLayer.add(marker)
        }

        for (point in log.unassigned) {
            val entry = LightEntry.Tapped(point)
            addMarker(
                GeoPoint(point.latitude, point.longitude),
                point.isRed,
                "Sans feu identifié",
                listOf(entry.line(), "Compteur : ${point.counterValue ?: "non spécifié"}")
            )
        }
        for (light in log.lights) {
            val hidden = light.entries.size - MAX_POPUP_ENTRIES
            addMarker(
                light.crossing.centre,
                light.latest.isRed,
                lightName(light.number),
                light.entries.take(MAX_POPUP_ENTRIES).map { it.line() } +
                    listOfNotNull("… et $hidden de plus".takeIf { hidden > 0 })
            )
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { mapView })
        }
    }
}

private const val MAX_POPUP_ENTRIES = 5

private val Crossing.centre: GeoPoint
    get() = GeoPoint((latA + latB) / 2, (lonA + lonB) / 2)

private fun LightEntry.line() = "${formatDateTime(datetime)} : ${stateLabel()} (${sourceLabel().lowercase()})"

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
