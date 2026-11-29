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
import com.mobilecomputing.manual_data_logger.data.location.LocationService
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrafficLightMapScreen(
    viewModel: TrafficLightViewModel
) {
    val context = LocalContext.current
    val points by viewModel.points.collectAsState()
    val scope = rememberCoroutineScope()
    val locationService = remember { LocationService(context) }

    remember {
        val prefs = context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE)
        Configuration.getInstance().load(context, prefs)
        Configuration.getInstance().userAgentValue = context.packageName
    }

    val dateFormat = remember { SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()) }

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
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    MapView(ctx).apply {
                        setTileSource(TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        controller.setZoom(15.0)

                        scope.launch {
                            val loc = locationService.getCurrentLocation()
                            if (loc != null) {
                                controller.setCenter(GeoPoint(loc.latitude, loc.longitude))
                            } else if (points.isNotEmpty()) {
                                controller.setCenter(GeoPoint(points.first().latitude, points.first().longitude))
                            } else {
                                controller.setCenter(GeoPoint(48.8566, 2.3522))
                            }
                        }
                    }
                },
                update = { mapView ->
                    mapView.overlays.clear()

                    val redDrawable = createMarkerDrawable(context, 0xFFC62828.toInt())
                    val greenDrawable = createMarkerDrawable(context, 0xFF2E7D32.toInt())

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

                        mapView.overlays.add(marker)
                    }
                    mapView.invalidate()
                }
            )
        }
    }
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
