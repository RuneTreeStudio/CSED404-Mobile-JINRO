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
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.FolderOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrafficLightMapScreen(
    viewModel: TrafficLightViewModel
) {
    val context = LocalContext.current
    val points by viewModel.points.collectAsState()
    val locationService = remember { LocationService(context) }

    val dateFormat = remember { SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()) }

    val crossings by viewModel.crossings.collectAsState()
    val sensing by viewModel.sensing.collectAsState()
    val highlighted = sensing.matched?.crossing ?: (sensing.mode as? Mode.Predicting)?.crossing

    // Separate layers, so a session's updates redraw one line and not every crossing and marker.
    val crossingLayer = remember { FolderOverlay() }
    val highlightLayer = remember { FolderOverlay() }
    val markerLayer = remember { FolderOverlay() }

    val mapView = remember {
        // Must be set before the first MapView exists.
        val prefs = context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE)
        Configuration.getInstance().load(context, prefs)
        Configuration.getInstance().userAgentValue = context.packageName

        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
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
            points.isNotEmpty() -> GeoPoint(points.first().latitude, points.first().longitude)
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

    LaunchedEffect(points) {
        val redDrawable = createMarkerDrawable(context, 0xFFC62828.toInt())
        val greenDrawable = createMarkerDrawable(context, 0xFF2E7D32.toInt())
        markerLayer.items.clear()

        for (point in points) {
            val marker = Marker(mapView)
            marker.position = GeoPoint(point.latitude, point.longitude)
            marker.icon = if (point.isRed) redDrawable else greenDrawable

            val stateStr = if (point.isRed) "Feu Rouge" else "Feu Vert"
            val counterStr = point.counterValue ?: "Non spécifié"
            val dateStr = dateFormat.format(Date(point.datetime))

            marker.title = "$stateStr (Compteur: $counterStr)"
            marker.snippet = "Date: $dateStr\nCap: ${point.orientation.toInt()}°"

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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { mapView })
        }
    }
}

private fun crossingLine(crossing: Crossing, color: Int, width: Float) = Polyline().apply {
    setPoints(
        listOf(GeoPoint(crossing.latA, crossing.lonA), GeoPoint(crossing.latB, crossing.lonB))
    )
    outlinePaint.color = color
    outlinePaint.strokeWidth = width
    setOnClickListener { _, _, _ -> false } // let taps reach the map
}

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
