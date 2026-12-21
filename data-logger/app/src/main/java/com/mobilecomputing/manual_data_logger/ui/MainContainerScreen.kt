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
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.coerceAtMost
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
import com.mobilecomputing.manual_data_logger.routing.LineCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.osmdroid.util.GeoPoint

/** @property inBar false for one light on the map, reached from the list in the settings or from the map */
enum class AppTab(val icon: ImageVector, val inBar: Boolean = true) {
    SENSING(Icons.AutoMirrored.Rounded.DirectionsWalk),
    ROUTES(Icons.Rounded.Route),
    LIGHTS(Icons.Rounded.Traffic, inBar = false),
    SETTINGS(Icons.Rounded.Settings);

    val title: String
        get() = when (this) {
            SENSING -> tr("Tracking", "Suivi")
            ROUTES -> tr("Routes", "Parcours")
            LIGHTS -> tr("Lights", "Feux")
            SETTINGS -> tr("Settings", "Réglages")
        }
}

/** What the sheet over the map shows: one light, or one state the user logged. */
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
    routeViewModel: RouteViewModel = viewModel(),
    runs: RunsViewModel = viewModel()
) {
    var tab by remember { mutableStateOf(AppTab.SENSING) }
    var shown by remember { mutableStateOf<Shown?>(null) }
    var full by remember { mutableStateOf(false) }
    // The light the list should bring into view, when coming back from it.
    var listFocus by remember { mutableStateOf<String?>(null) }
    // The lights list, a page of the settings, and whether the light shown came from it.
    var listOpen by remember { mutableStateOf(false) }
    var fromList by remember { mutableStateOf(false) }
    var lightFrom by remember { mutableStateOf(AppTab.SENSING) } // where back goes from one light
    var selectedRunId by remember { mutableStateOf<Long?>(null) }
    var runListOpen by remember { mutableStateOf(false) } // the saved routes, in the Routes tab
    var openRunId by remember { mutableStateOf<Long?>(null) } // a run whose pace is shown, in the Routes tab
    var runsOf by remember { mutableStateOf<Long?>(null) } // the saved route whose runs are listed
    var recentre by remember { mutableIntStateOf(0) } // a new value centres the map on the user
    var panelsHeight by remember { mutableIntStateOf(0) } // in pixels, 0 when no panel is shown
    var bannerHeight by remember { mutableIntStateOf(0) } // of the banner of a route followed, in pixels
    var askedId by remember { mutableStateOf<String?>(null) }
    var dialOpen by remember { mutableStateOf(false) }
    var recording by rememberSaveable { mutableStateOf(false) }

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
    val adding by viewModel.lightToAdd.collectAsState()
    val counterValue by viewModel.counterValue.collectAsState()
    val log by viewModel.lightLog.collectAsState()
    val cycles by viewModel.cycles.collectAsState()
    val mapLights by viewModel.mapLights.collectAsState()
    val runTrack by runs.track.collectAsState()
    val savedRuns by runs.saved.collectAsState()

    val selectedRun = savedRuns.find { it.id == selectedRunId }
    val selectedLine = remember(selectedRun?.line) { selectedRun?.let { LineCodec.decode(it.line) } }
    val selectedLights by produceState<Int?>(null, selectedLine, crossings) {
        value = null
        val line = selectedLine ?: return@produceState
        val run = selectedRun ?: return@produceState
        value = withContext(Dispatchers.Default) { run.lightsOn(line, crossings).size }
    }
    val openRun by produceState<OpenRun?>(null, openRunId) {
        value = null
        val id = openRunId ?: return@produceState
        value = runs.open(id)
        if (value == null) openRunId = null // deleted meanwhile
    }
    val placing = tab == AppTab.ROUTES && route.choosing
    // A route followed in its tab is shown as in a navigation app.
    val following = tab == AppTab.ROUTES && (route.running || route.busy) && !route.choosing
    val navigating = following && route.running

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

    val toLog = remember(crossings, mapLights) { lightsToLog(crossings, mapLights) }
    val pinned = remember(navigating, route.route, route.progress?.metres, crossings) {
        if (navigating) route.lightsAhead(crossings) else emptyList()
    }
    val marks = LightMarks(
        cycles = mapLights.map {
            CycleMarker(it.crossing.id, it.crossing.centre, forecast(it), selected = it.crossing.id == shownLightId)
        },
        toLog = toLog.map {
            PlainMarker(it.id, it.centre, probable = it.signal == SignalStatus.NEAR, selected = it.id == shownLightId)
        },
        pinned = pinned,
        onRoute = navigating
    )
    val focus = remember(shownLightId, shownPoint?.id) {
        shownPoint?.let { MapFocus(it.latitude, it.longitude) }
            ?: crossings.find { it.id == shownLightId }?.centre?.let { MapFocus(it.latitude, it.longitude) }
    }

    fun open(next: AppTab) {
        if (tab == AppTab.ROUTES && next != AppTab.ROUTES) routeViewModel.stopChoosing()
        tab = next
        shown = null
        listOpen = false
        listFocus = null
    }
    /** Shows one light or state on the map, over which its sheet opens. */
    fun show(next: Shown, fromTheList: Boolean) {
        if (tab != AppTab.LIGHTS) lightFrom = tab
        tab = AppTab.LIGHTS
        shown = next
        fromList = fromTheList
        full = false
    }
    fun back() {
        when {
            tab == AppTab.LIGHTS -> {
                listFocus = shownLightId
                shown = null
                tab = lightFrom
            }
            listOpen -> listOpen = false
            else -> open(AppTab.SENSING)
        }
    }
    BackHandler(enabled = tab != AppTab.SENSING) { back() }
    BackHandler(enabled = dialOpen) { dialOpen = false }
    LaunchedEffect(shown, shownPoint) { if (shown is Shown.Point && shownPoint == null) back() }

    Scaffold(
        bottomBar = {
            NavigationBar {
                for (item in AppTab.entries.filter { it.inBar }) {
                    NavigationBarItem(
                        selected = tab == item || (item == AppTab.SETTINGS && tab == AppTab.LIGHTS && fromList),
                        onClick = { open(item) },
                        icon = {
                            // A run is being recorded, whichever tab is open.
                            BadgedBox(badge = { if (item == AppTab.ROUTES && runTrack?.recording == true) Badge() }) {
                                Icon(item.icon, contentDescription = item.title)
                            }
                        },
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
                .consumeWindowInsets(innerPadding) // so that a field over the keyboard only adds what is left
        ) {
            val halfHeight = maxHeight * 0.5f
            // The map's buttons and credits rise above the panels, no higher than the middle: a sheet pulled up hides them.
            val panelsHeightDp = with(LocalDensity.current) { panelsHeight.toDp() }
            val panelsTop by animateDpAsState(
                if (panelsHeight == 0) 0.dp else (panelsHeightDp + PANEL_MARGIN).coerceAtMost(halfHeight),
                label = "panels"
            )
            val runListHeight = maxHeight * 0.4f
            val sheetHeight by animateDpAsState(if (full) maxHeight * 0.85f else maxHeight * 0.5f, label = "sheet")
            // The panels lie over the map, which keeps its size and its buttons where they are.
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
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
                                is MapTap.Open -> show(Shown.Light(tap.crossing.id), fromTheList = false)
                            }
                        },
                        route = route,
                        placing = placing,
                        onPlace = routeViewModel::addPoint,
                        entry = entry,
                        onEntryTap = viewModel::tapForEntry,
                        onMoveEnd = { end, lat, lon ->
                            if (adding != null) viewModel.moveLightEnd(end, lat, lon) else viewModel.moveDraftEnd(end, lat, lon)
                        },
                        adding = adding,
                        onAddTap = viewModel::tapForLight,
                        actions = {
                            // Only while nothing else is asked of the user, so one thing is done at a time.
                            val free = entry == null && adding == null && !recording && !route.choosing
                            if (tab == AppTab.SENSING && state.running && free) {
                                EntryDial(
                                    open = dialOpen,
                                    pending = counterValue,
                                    onToggle = { dialOpen = !dialOpen },
                                    onRecord = {
                                        dialOpen = false
                                        recording = true
                                    },
                                    onAddLight = {
                                        dialOpen = false
                                        askedId = null
                                        viewModel.startAddingLight()
                                    }
                                )
                            }
                        },
                        picking = tab == AppTab.SENSING || placing,
                        lights = marks,
                        onLightTap = { id -> show(Shown.Light(id), fromTheList = false) },
                        points = PointMarks(log.unassigned, shownPoint),
                        focus = focus,
                        track = runTrack?.segments.orEmpty(),
                        preview = (openRun?.line ?: selectedLine).takeIf { tab == AppTab.ROUTES },
                        bottomInset = panelsTop,
                        recentre = recentre,
                        navigating = navigating,
                        topInset = if (following) with(LocalDensity.current) { bannerHeight.toDp() } else 0.dp,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (following) {
                        RouteBanner(
                            route,
                            stale = isStale(state.fix),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .onSizeChanged { bannerHeight = it.height } // with its margins
                                .padding(8.dp)
                        )
                    } else if ((tab == AppTab.SENSING || tab == AppTab.ROUTES) && state.running && !route.choosing) {
                        StatusPill(
                            state,
                            viewModel,
                            Modifier
                                .align(Alignment.TopCenter)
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
                // The panels float over the map, clear of the edges of the screen and of the bottom bar.
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(PANEL_MARGIN)
                        .onSizeChanged { panelsHeight = it.height }
                ) { when (tab) {
                    AppTab.SENSING -> SensingPanel(
                        state, viewModel, routeViewModel, asked,
                        onCancelAsked = { askedId = null },
                        recording = recording,
                        onCloseRecording = { recording = false }
                    )
                    AppTab.ROUTES -> RunsPanel(
                        state, viewModel, runs, routeViewModel,
                        selected = selectedRun,
                        selectedLights = selectedLights,
                        onSelect = { selectedRunId = it?.id },
                        listOpen = runListOpen,
                        onListOpen = { runListOpen = it },
                        listMaxHeight = runListHeight,
                        onRecord = { recentre++ },
                        openRunId = openRunId,
                        openRun = openRun?.takeIf { it.record.id == openRunId },
                        onOpenRun = { openRunId = it },
                        runsOf = runsOf,
                        onRunsOf = { runsOf = it }
                    )
                    AppTab.SETTINGS -> Unit
                    AppTab.LIGHTS -> if (shown != null) Sheet(
                        // One light takes only the room it needs; pulled up, it grows.
                        height = if (!full) null else sheetHeight,
                        maxHeight = halfHeight,
                        onUp = { full = true },
                        onDown = { if (full) full = false else back() }
                    ) {
                        run {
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
                                    onBack = ::back
                                )
                                toLogShown != null -> LightToLogPanel(
                                    toLogShown,
                                    lightToLogText(
                                        logged = log.lights.any { it.crossing.id == toLogShown.id },
                                        downloaded = cycles != null
                                    ),
                                    onBack = ::back
                                )
                            }
                        }
                    }
                } }
            }
            // Its own screen: the map stays behind it, as it was, for when the user comes back.
            if (tab == AppTab.SETTINGS) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    if (listOpen) {
                        LightsList(
                            viewModel,
                            focusId = listFocus,
                            onBack = ::back,
                            onShowLight = { show(Shown.Light(it), fromTheList = true) },
                            onShowPoint = { show(Shown.Point(it.id), fromTheList = true) }
                        )
                    } else {
                        SettingsScreen(
                            onOpenLights = { listOpen = true },
                            sensing = state.running,
                            onStopSensing = {
                                viewModel.stopSensing()
                                open(AppTab.SENSING) // where it starts again
                            }
                        )
                    }
                }
            }
        }
    }
}

/** A sheet of two heights: pulled up, it grows; pulled down, it shrinks, then goes away. */
@Composable
private fun Sheet(
    height: androidx.compose.ui.unit.Dp?,
    maxHeight: androidx.compose.ui.unit.Dp,
    onUp: () -> Unit,
    onDown: () -> Unit,
    content: @Composable () -> Unit
) {
    val threshold = with(LocalDensity.current) { DRAG_DP.dp.toPx() }
    var dragged by remember { mutableFloatStateOf(0f) }
    FloatingPanel(
        Modifier.then(if (height != null) Modifier.height(height) else Modifier.heightIn(max = maxHeight))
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
            Box(if (height != null) Modifier.weight(1f) else Modifier) { content() }
        }
    }
}

/** The lights still ahead on the route followed, where they are, in its order. */
private fun RouteState.lightsAhead(crossings: List<com.mobilecomputing.manual_data_logger.data.db.Crossing>): List<PinnedLight> {
    val lights = route?.lights ?: return emptyList()
    val metres = progress?.metres ?: -1.0
    val byId = crossings.associateBy { it.id }
    return lights.filter { it.metres > metres }.mapNotNull { stop -> byId[stop.lightId]?.let { PinnedLight(it.id, it.centre) } }
}

/** Every state the user tapped, with or without a light. */
private fun LightLog.points(): List<TrafficLightPoint> =
    unassigned + lights.flatMap { light -> light.entries.mapNotNull { (it as? LightEntry.Tapped)?.point } }

val com.mobilecomputing.manual_data_logger.data.db.Crossing.centre: GeoPoint
    get() = GeoPoint((latA + latB) / 2, (lonA + lonB) / 2)
