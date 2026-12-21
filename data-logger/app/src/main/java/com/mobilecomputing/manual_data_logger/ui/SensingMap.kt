package com.mobilecomputing.manual_data_logger.ui

import android.Manifest
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LocationDisabled
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.data.location.LocationService
import com.mobilecomputing.manual_data_logger.data.sensor.CompassReading
import com.mobilecomputing.manual_data_logger.geo.angleBetween
import com.mobilecomputing.manual_data_logger.geo.normalizeDegrees
import com.mobilecomputing.manual_data_logger.routing.cutAt
import com.mobilecomputing.manual_data_logger.routing.GeoPoint as RoutePoint
import com.mobilecomputing.manual_data_logger.sensing.Fix
import com.mobilecomputing.manual_data_logger.sensing.Heading
import com.mobilecomputing.manual_data_logger.sensing.SensingConfig
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import com.mobilecomputing.manual_data_logger.sensing.Tier
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.FolderOverlay
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

private val CROSSING_COLOR = Color(0xFF1565C0)
private val NO_SIGNAL_COLOR = Color(0xFF616161)
private val CURRENT_COLOR = Color(0xFFFF8F00)
private val VALIDATE_COLOR = Color(0xFF8E24AA)
private val USER_COLOR = Color(0xFF00838F)
private val STALE_COLOR = Color(0xFF757575)

val POHANG = GeoPoint(36.019, 129.343)
private const val TURN_STEP_MS = 33L
private const val MOVE_MS = 400L // shorter than the time between two fixes
private const val CHOOSING_ZOOM = 15.0
private const val DRAWING_ZOOM = 20.0
private const val TAP_TOLERANCE_DP = 28f
private const val PREVIEW_ROOM_BELOW = 0.8 // of the height of a saved run, left free under it for the sheet
private val PREVIEW_MARGIN = 32.dp
private val CREDITS_ABOVE = 4.dp // from the bottom of the map, or the top of the panels, to the line of the credits

/**
 * The user's live position among the crossings, with the one(s) the session is about highlighted.
 *
 * @param compass of the screen, only to draw where the user is facing
 * @param asked the crossing without a signal that the user is being asked about after tapping it
 * @param placing true while the user places the points of a route: taps then go to [onPlace]
 * @param onPlace gets the latitude and longitude of every tap while [placing], instead of [onTap]
 * @param entry the light just recorded: its crossing blinks, and while it is being chosen taps go to [onEntryTap]
 * @param onMoveEnd gets each move of an end of the crossing the user is drawing
 * @param picking whether taps near the user are about the session: false while the list or the settings are open
 * @param lights every light with its expected colour, tapped to see it in [onLightTap]
 * @param points the light states logged without a crossing, and the one shown, if any
 * @param focus where to look: the map stops following the user to show it
 * @param adding a light the user is adding: taps then show its crossing, or move the ends of a new one
 * @param actions buttons above the position button
 * @param track the run being recorded, one line per stretch between pauses
 * @param preview a saved run the user looks at: the map shows it whole
 * @param bottomInset how high the panels floating over the bottom of the map reach: its buttons and credits stay above
 * @param recentre each new value centres the map on the user, who it then follows, as the position button does
 */
@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun SensingMap(
    state: SensingState,
    compass: StateFlow<CompassReading?>,
    crossings: List<Crossing>,
    asked: Crossing?,
    onTap: (MapTap) -> Unit,
    route: RouteState,
    placing: Boolean,
    onPlace: (Double, Double) -> Unit,
    entry: LastEntry? = null,
    onEntryTap: (Double, Double, Double) -> Unit = { _, _, _ -> },
    onMoveEnd: (Int, Double, Double) -> Unit = { _, _, _ -> },
    picking: Boolean = true,
    lights: LightMarks = LightMarks(),
    onLightTap: (String) -> Unit = {},
    points: PointMarks = PointMarks(),
    focus: MapFocus? = null,
    adding: EntryStep? = null,
    onAddTap: (Double, Double, Double) -> Unit = { _, _, _ -> },
    actions: @Composable () -> Unit = {},
    track: List<List<RoutePoint>> = emptyList(),
    preview: List<RoutePoint>? = null,
    bottomInset: Dp = 0.dp,
    recentre: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val fix = state.fix
    val stale = isStale(fix)
    var following by remember { mutableStateOf(true) }
    var headingUp by rememberSaveable { mutableStateOf(false) }
    var turnedByHand by remember { mutableStateOf(false) } // then the map stays as the user left it
    // Where the north is on screen, clockwise from up. Read by the needle only, so the map is not recomposed as it turns.
    val mapOrientation = remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val locationPermissions = rememberMultiplePermissionsState(
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    )
    val granted = locationPermissions.permissions
        .first { it.permission == Manifest.permission.ACCESS_FINE_LOCATION }.status.isGranted
    var legendOpen by remember { mutableStateOf(false) }
    val touching = remember { AtomicBoolean() }

    val handleTap by rememberUpdatedState { latitude: Double, longitude: Double, tolerance: Double ->
        if (!picking) {
            false
        } else if (placing) {
            onPlace(latitude, longitude)
            true
        } else if (adding != null) {
            if (adding !is EntryStep.Drawing) onAddTap(latitude, longitude, tolerance)
            true
        } else if (entry != null) {
            // While drawing, a tap beside the ends must not do anything else.
            if (entry.step !is EntryStep.Drawing) onEntryTap(latitude, longitude, tolerance)
            true
        } else {
            val tap = state.tapAt(latitude, longitude, tolerance, crossings)
            tap?.let(onTap)
            tap != null
        }
    }
    val crossingLayer = remember { FolderOverlay() }
    val routeLine = remember { RouteLineOverlay(context.resources.displayMetrics.density) }
    val routeMarks = remember { RouteMarksOverlay(context.resources.displayMetrics.density) }
    val trackLine = remember { TrackLineOverlay(context.resources.displayMetrics.density) }
    val live = remember {
        LiveOverlay(context.resources.displayMetrics.density) { lat, lon, m -> handleTap(lat, lon, m) }
    }
    val entryLayer = remember {
        EntryOverlay(context.resources.displayMetrics.density) { end, lat, lon -> onMoveEnd(end, lat, lon) }
    }
    val cycleLayer = remember { CycleOverlay(context.resources.displayMetrics.density) { onLightTap(it) } }
    val pointLayer = remember { PointOverlay(context.resources.displayMetrics.density) }
    val credits = remember { CopyrightOverlay(context) }
    val mapView = remember {
        createMapView(context).apply {
            isTilesScaledToDpi = true
            maxZoomLevel = 21.0
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(13.0)
            controller.setCenter(POHANG)
            // The countdowns above the route, the highlights and the user, so they stay readable on the way. Only
            // the numbers to answer go above them. Taps go to the top first: the session's crossings near the user,
            // with those numbers, before the lights.
            overlays.addAll(
                listOf(
                    routeLine, trackLine, crossingLayer, live, routeMarks, cycleLayer, pointLayer, live.labels,
                    entryLayer, credits
                )
            )
            val gestures = MapGestures(this) {
                headingUp = false
                turnedByHand = true
            }
            onTouch(touching, gestures) { following = false }
        }
    }

    LaunchedEffect(crossings) {
        val density = context.resources.displayMetrics.density
        crossingLayer.items.clear()
        val (signalled, unsignalled) = crossings.partition { it.hasSignal }
        // First, so they stay under the crossings that matter more.
        unsignalled.forEach {
            crossingLayer.add(crossingLine(it, NO_SIGNAL_COLOR.toArgb(), 2 * density))
        }
        signalled.forEach {
            crossingLayer.add(
                crossingLine(it, CROSSING_COLOR.toArgb(), 4 * density).apply {
                    if (it.signal == SignalStatus.NEAR) {
                        outlinePaint.pathEffect = DashPathEffect(floatArrayOf(5 * density, 4 * density), 0f)
                    }
                }
            )
        }
        mapView.invalidate()
    }

    val highlights = state.highlights(asked)
    LaunchedEffect(fix, stale, highlights) {
        live.fix = fix
        live.stale = stale
        live.highlights = highlights
        mapView.invalidate()
    }

    LaunchedEffect(lights) {
        cycleLayer.markers = lights.cycles
        cycleLayer.plain = lights.toLog
        mapView.invalidate()
    }
    LaunchedEffect(points) {
        pointLayer.points = points
        mapView.invalidate()
    }
    LaunchedEffect(focus) {
        val target = focus ?: return@LaunchedEffect
        following = false
        mapView.controller.animateTo(GeoPoint(target.latitude, target.longitude), target.zoom, MOVE_MS)
    }
    // Without a session, still start where the user is.
    LaunchedEffect(Unit) {
        if (fix != null || focus != null) return@LaunchedEffect
        val here = LocationService(context).getCurrentLocation() ?: return@LaunchedEffect
        if (state.fix == null && focus == null) {
            mapView.controller.setZoom(17.0)
            mapView.controller.setCenter(GeoPoint(here.latitude, here.longitude))
        }
    }

    // The halo blinks as long as the user may want to check the crossing.
    val blinking = entry?.crossing?.takeIf { entry.step == EntryStep.Saved }
    val drawing = (entry?.step ?: adding) as? EntryStep.Drawing
    LaunchedEffect(blinking, entry?.blink) {
        entryLayer.blinking = blinking
        mapView.invalidate()
        while (blinking != null) {
            delay(TURN_STEP_MS)
            mapView.invalidate()
        }
    }
    LaunchedEffect(drawing) {
        entryLayer.draft = drawing
        mapView.invalidate()
    }
    // Close up on the new crossing, and keep the map still while its ends are placed.
    LaunchedEffect(drawing != null) {
        val draft = drawing ?: return@LaunchedEffect
        following = false
        mapView.controller.setZoom(DRAWING_ZOOM)
        mapView.controller.setCenter(GeoPoint((draft.a.lat + draft.b.lat) / 2, (draft.a.lon + draft.b.lon) / 2))
    }

    // The compass changes many times a second, so it goes straight to the map rather than through a recomposition.
    val sensed by rememberUpdatedState(state.heading)
    val declination by rememberUpdatedState(
        remember(fix?.latitude?.toInt(), fix?.longitude?.toInt()) { fix?.let { declinationAt(it.latitude, it.longitude) } ?: 0f }
    )
    // Choosing a route is easier with the north up, and the map must not turn while the user looks around.
    val turning by rememberUpdatedState(headingUp && !route.choosing)
    val held by rememberUpdatedState(!following && headingUp && !route.choosing)
    val byHand by rememberUpdatedState(turnedByHand)
    LaunchedEffect(Unit) {
        while (true) {
            delay(TURN_STEP_MS)
            val heading = shownHeading(sensed, compass.value, declination)
            val before = live.heading
            val moved = heading?.source != before?.source ||
                heading != null && before != null && angleBetween(heading.degrees, before.degrees) >= 1
            if (moved) live.heading = heading

            val shown = normalizeDegrees(-mapView.mapOrientation.toDouble())
            val target = when {
                turning -> live.heading?.degrees ?: shown
                byHand -> shown
                else -> 0.0
            }
            val turn = !held && !touching.get() && angleBetween(shown, target) >= 0.5
            if (turn) mapView.setMapOrientation(-turnTowards(shown, target, TURN_STEP_MS).toFloat(), false)
            if (moved || turn) mapView.invalidate()
            val north = normalizeDegrees(mapView.mapOrientation.toDouble()).toFloat()
            mapOrientation.floatValue = north
        }
    }

    LaunchedEffect(route, crossings) {
        // Drawn on the pavements, while the runner is followed along the middle of the streets.
        val (done, left) = route.route?.let { it.drawn.line.cutAt(it.drawnMetres(route.progress?.metres ?: 0.0)) }
            ?: Pair(emptyList(), emptyList())
        routeLine.done = done
        routeLine.left = left
        routeMarks.points = route.points
        routeMarks.passed = route.passed
        routeMarks.waits = (route.progress?.ahead?.lights ?: route.route?.lights.orEmpty()).waitMarks(crossings)
        mapView.invalidate()
    }

    LaunchedEffect(track, preview) {
        trackLine.track = track
        trackLine.preview = preview
        mapView.invalidate()
    }
    val creditsOffset = with(LocalDensity.current) { Pair(PANEL_MARGIN.roundToPx(), (bottomInset + CREDITS_ABOVE).roundToPx()) }
    LaunchedEffect(creditsOffset) {
        credits.setOffset(creditsOffset.first, creditsOffset.second)
        mapView.invalidate()
    }

    // The whole saved run, in the upper part of the map, which the sheet does not cover.
    val previewMargin = with(LocalDensity.current) { PREVIEW_MARGIN.roundToPx() }
    LaunchedEffect(preview) {
        val line = preview?.takeIf { it.size >= 2 } ?: return@LaunchedEffect
        following = false
        val box = BoundingBox.fromGeoPoints(line.map { GeoPoint(it.lat, it.lon) })
        val tall = box.latNorth - box.latSouth
        mapView.zoomToBoundingBox(
            BoundingBox(box.latNorth, box.lonEast, box.latSouth - tall * PREVIEW_ROOM_BELOW, box.lonWest),
            true,
            previewMargin
        )
    }

    // Zooms only when the tier changes, so the user's own zoom is kept in between.
    val zoom = state.tier.zoom
    var appliedZoom by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(route.choosing) {
        // A wide view to choose where to go, which must not move under the finger.
        if (route.choosing && fix != null) {
            mapView.controller.setZoom(CHOOSING_ZOOM)
            mapView.controller.setCenter(GeoPoint(fix.latitude, fix.longitude))
        }
        appliedZoom = null
        following = !route.choosing
        if (route.choosing) turnedByHand = false
    }
    // Asked from outside the map, when a run starts being recorded. Right away, even before the session's first fix.
    LaunchedEffect(recentre) {
        if (recentre == 0) return@LaunchedEffect
        following = true
        val here = fix?.let { GeoPoint(it.latitude, it.longitude) }
            ?: LocationService(context).getCurrentLocation()?.let { GeoPoint(it.latitude, it.longitude) }
            ?: return@LaunchedEffect
        mapView.controller.animateTo(here, zoom, MOVE_MS)
        appliedZoom = zoom
    }
    LaunchedEffect(fix, zoom, following) {
        if (fix == null || !following || touching.get()) return@LaunchedEffect
        val position = GeoPoint(fix.latitude, fix.longitude)
        if (appliedZoom == null) {
            mapView.controller.setZoom(zoom)
            mapView.controller.setCenter(position)
        } else {
            mapView.controller.animateTo(position, zoom.takeIf { it != appliedZoom }, MOVE_MS)
        }
        appliedZoom = zoom
    }

    Box(modifier.clipToBounds()) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { mapView })
        Legend(
            open = legendOpen,
            withRoute = route.route != null,
            withTrack = track.any { it.size >= 2 },
            withPreview = preview != null,
            onToggle = { legendOpen = !legendOpen },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = PANEL_MARGIN, end = 8.dp, bottom = bottomInset + 24.dp) // above the map's credits
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(top = 8.dp, end = PANEL_MARGIN, bottom = bottomInset + PANEL_MARGIN),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NorthButton(mapOrientation) {
                headingUp = false
                turnedByHand = false // the map then turns back to the north
            }
            actions()
            val button = locateButton(granted, following, headingUp, route.choosing)
            LocateFab(button, enabled = !(route.choosing && button == LocateButton.COMPASS_OFF)) {
                when (button) {
                    LocateButton.NO_PERMISSION -> locationPermissions.launchMultiplePermissionRequest()
                    LocateButton.CENTER -> {
                        appliedZoom = null
                        following = true
                        // Without a session there is no position to follow: the map is centred once.
                        if (fix == null) scope.launch {
                            LocationService(context).getCurrentLocation()?.let {
                                mapView.controller.animateTo(GeoPoint(it.latitude, it.longitude), 17.0, MOVE_MS)
                            }
                        }
                    }
                    LocateButton.COMPASS_OFF -> {
                        headingUp = true
                        turnedByHand = false
                    }
                    LocateButton.COMPASS_ON -> headingUp = false
                }
            }
        }
    }
}

/** Shown while the north is not up: its needle points to it, and a tap turns the map back. */
@Composable
private fun NorthButton(mapOrientation: FloatState, onClick: () -> Unit) {
    val shown by remember { derivedStateOf { angleBetween(mapOrientation.floatValue.toDouble(), 0.0) >= 1 } }
    if (!shown) return
    // As wide as the buttons under it, so all are centred on one line.
    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Surface(
        onClick = onClick,
        modifier = Modifier.size(36.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 3.dp
    ) {
        Icon(
            Icons.Rounded.Navigation,
            contentDescription = northUp(),
            tint = Color(0xFFD32F2F),
            modifier = Modifier.padding(6.dp).graphicsLayer { rotationZ = mapOrientation.floatValue }
        )
    } }
}

@Composable
private fun LocateFab(button: LocateButton, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (icon, description) = when (button) {
        LocateButton.NO_PERMISSION -> Icons.Rounded.LocationDisabled to tr("Allow location", "Autoriser la position")
        LocateButton.CENTER -> Icons.Rounded.MyLocation to tr("Centre on my position", "Centrer sur ma position")
        LocateButton.COMPASS_OFF ->
            Icons.Rounded.Explore to tr("Turn the map with my heading", "Tourner la carte selon ma direction")
        LocateButton.COMPASS_ON -> Icons.Rounded.Explore to northUp()
    }
    val active = button == LocateButton.CENTER || button == LocateButton.COMPASS_ON
    SmallFloatingActionButton(
        onClick = { if (enabled) onClick() },
        containerColor = if (button == LocateButton.COMPASS_ON) colors.primaryContainer else colors.surface,
        contentColor = if (active) colors.primary else colors.onSurfaceVariant
    ) {
        Icon(icon, contentDescription = description)
    }
}

/** Wide enough to show the nearest crossing: each tier spans a range of distances to it. */
private val Tier.zoom: Double
    get() = when (this) {
        Tier.AT_CROSSING -> 19.0
        Tier.NEAR, Tier.STATIONARY -> 17.0
        Tier.FAR -> 16.0
    }

/** True once [fix] is too old to be where the user is now. */
@Composable
fun isStale(fix: Fix?): Boolean {
    var stale by remember { mutableStateOf(false) }
    LaunchedEffect(fix) {
        if (fix == null) return@LaunchedEffect
        val remaining = fix.elapsedMs + SensingConfig.FIX_MAX_AGE_MS - SystemClock.elapsedRealtime()
        if (remaining > 0) {
            stale = false
            delay(remaining)
        }
        stale = true
    }
    return stale
}

@Composable
private fun Legend(
    open: Boolean,
    withRoute: Boolean,
    withTrack: Boolean,
    withPreview: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier
) {
    Surface(
        onClick = onToggle,
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
    ) {
        if (open) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                LegendDot(tr(
                    "Estimated cycle: the arc empties until the change",
                    "Cycle estimé : l'arc se vide jusqu'au changement"
                ))
                LegendRow(CURRENT_COLOR, tr("Current or nearest", "Actuel ou le plus proche"))
                LegendRow(VALIDATE_COLOR, tr("To confirm", "À valider"))
                LegendRow(CROSSING_COLOR, tr("With a light", "Avec feu"))
                LegendRow(CROSSING_COLOR, tr("Likely light", "Feu probable"), dashed = true)
                LegendRow(NO_SIGNAL_COLOR, tr("No known light", "Sans feu connu"), thickness = 2.dp)
                if (withRoute) LegendRow(ROUTE_COLOR, tr("Route, and waits at lights", "Parcours, et attente aux feux"))
                if (withPreview) LegendRow(ROUTE_COLOR, tr("Usual route", "Parcours habituel"), dashed = true)
                if (withTrack) LegendRow(TRACK_COLOR, tr("Recorded run", "Parcours enregistré"))
            }
        } else {
            Icon(Icons.Rounded.Info, contentDescription = tr("Legend", "Légende"), modifier = Modifier.padding(8.dp))
        }
    }
}

@Composable
private fun LegendDot(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.width(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(7.dp).background(Color(0xFF2E7D32), CircleShape))
            Box(Modifier.size(7.dp).background(Color(0xFFC62828), CircleShape))
        }
        Text(text, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun LegendRow(color: Color, text: String, dashed: Boolean = false, thickness: Dp = 4.dp) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(Modifier.width(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            if (dashed) repeat(2) { Box(Modifier.size(6.dp, thickness).background(color)) }
            else Box(Modifier.size(16.dp, thickness).background(color))
        }
        Text(text, style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * Draws what changes every second, under the lights but for its [labels], which report taps as a position and a
 * tolerance in metres.
 */
private class LiveOverlay(
    private val density: Float,
    private val onTap: (Double, Double, Double) -> Boolean
) : Overlay() {
    var fix: Fix? = null
    var heading: Heading? = null
    var stale = false
    var highlights = emptyList<Highlight>()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 14 * density
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun draw(canvas: Canvas, projection: Projection) {
        highlights.forEach { drawHighlight(canvas, projection, it) }
        fix?.let { drawUser(canvas, projection, it) }
    }

    /** Above the lights: the numbers of the crossings the user has to choose from, and the taps. */
    val labels = object : Overlay() {
        override fun draw(canvas: Canvas, projection: Projection) =
            canvas.upright(projection) { highlights.forEach { drawLabel(canvas, projection, it) } }

        override fun onSingleTapConfirmed(event: MotionEvent, mapView: MapView): Boolean = tap(event, mapView)
    }

    private fun drawHighlight(canvas: Canvas, projection: Projection, highlight: Highlight) {
        val (a, b) = projection.ends(highlight.crossing)
        val width = if (highlight.role == HighlightRole.NEAREST) 6 * density else 10 * density
        fun stroke(color: Color, width: Float) {
            line.color = color.toArgb()
            line.strokeWidth = width
            canvas.drawLine(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat(), line)
        }
        stroke(Color.White, width + 4 * density)
        stroke(highlight.color, width)
    }

    private fun drawLabel(canvas: Canvas, projection: Projection, highlight: Highlight) {
        val label = highlight.label ?: return
        val a = projection.onScreen(GeoPoint(highlight.crossing.latA, highlight.crossing.lonA))
        val b = projection.onScreen(GeoPoint(highlight.crossing.latB, highlight.crossing.lonB))
        val x = (a.x + b.x) / 2f
        val y = (a.y + b.y) / 2f
        disc(canvas, x, y, 11 * density, highlight.color)
        canvas.drawText(label, x, y - (text.ascent() + text.descent()) / 2, text)
    }

    private fun drawUser(canvas: Canvas, projection: Projection, fix: Fix) {
        val centre = projection.toPixels(GeoPoint(fix.latitude, fix.longitude), null)
        val x = centre.x.toFloat()
        val y = centre.y.toFloat()
        val color = if (stale) STALE_COLOR else USER_COLOR

        fill.color = color.copy(alpha = 0.15f).toArgb()
        val radius = projection.metersToPixels(fix.accuracy, fix.latitude, projection.zoomLevel)
        canvas.drawCircle(x, y, radius, fill)

        // As wide as the heading is uncertain: a rough guess must not look like a compass.
        heading?.takeIf { !stale }?.let {
            fill.color = color.copy(alpha = 0.45f).toArgb()
            val reach = 36 * density
            canvas.drawArc(
                RectF(x - reach, y - reach, x + reach, y + reach),
                (it.degrees - it.sigma - 90).toFloat(), // 0° is east here, north on a compass
                (2 * it.sigma).toFloat(),
                true,
                fill
            )
        }
        disc(canvas, x, y, 8 * density, color)
    }

    private fun disc(canvas: Canvas, x: Float, y: Float, radius: Float, color: Color) {
        fill.color = android.graphics.Color.WHITE
        canvas.drawCircle(x, y, radius + 2 * density, fill)
        fill.color = color.toArgb()
        canvas.drawCircle(x, y, radius, fill)
    }

    private fun tap(event: MotionEvent, mapView: MapView): Boolean {
        val projection = mapView.projection
        val point = projection.fromPixels(event.x.toInt(), event.y.toInt())
        val pixelsPerMetre = projection.metersToPixels(1f, point.latitude, projection.zoomLevel)
        return onTap(
            point.latitude, point.longitude, (TAP_TOLERANCE_DP * density / pixelsPerMetre).toDouble()
        )
    }

    private val Highlight.color: Color
        get() = if (role == HighlightRole.TO_VALIDATE) VALIDATE_COLOR else CURRENT_COLOR

    private fun Projection.ends(crossing: Crossing): Pair<Point, Point> = Pair(
        toPixels(GeoPoint(crossing.latA, crossing.lonA), null),
        toPixels(GeoPoint(crossing.latB, crossing.lonB), null)
    )
}

/** Keeps [touching] up to date, and calls [onPan] on a one-finger drag. Zooming does not count. */
private fun MapView.onTouch(touching: AtomicBoolean, gestures: MapGestures, onPan: () -> Unit) {
    val slop = ViewConfiguration.get(context).scaledTouchSlop
    var downX = 0f
    var downY = 0f
    var single = false
    setOnTouchListener { _, event ->
        gestures.onTouch(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                single = true
                touching.set(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> single = false
            MotionEvent.ACTION_MOVE ->
                if (single && hypot(event.x - downX, event.y - downY) > slop) onPan()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touching.set(false)
        }
        false // the map still handles the gesture
    }
}

/** A map with OpenStreetMap tiles. Sets up osmdroid, which must happen before a MapView exists. */
fun createMapView(context: Context): MapView {
    val prefs = context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE)
    Configuration.getInstance().load(context, prefs)
    Configuration.getInstance().userAgentValue = context.packageName
    return MapView(context).apply {
        setTileSource(TileSourceFactory.MAPNIK)
        setMultiTouchControls(true)
    }
}

fun crossingLine(crossing: Crossing, color: Int, width: Float) = Polyline().apply {
    setPoints(
        listOf(GeoPoint(crossing.latA, crossing.lonA), GeoPoint(crossing.latB, crossing.lonB))
    )
    outlinePaint.color = color
    outlinePaint.strokeWidth = width
    setOnClickListener { _, _, _ -> false } // let taps reach the map
}

private fun northUp() = tr("Put north back up", "Remettre le nord en haut")
