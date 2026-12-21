package com.mobilecomputing.manual_data_logger.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobilecomputing.manual_data_logger.data.cloud.CycleDownload
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.RunRoute
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.routing.Ahead
import com.mobilecomputing.manual_data_logger.routing.CycleWaits
import com.mobilecomputing.manual_data_logger.routing.Departure
import com.mobilecomputing.manual_data_logger.routing.GeoPoint
import com.mobilecomputing.manual_data_logger.routing.LightLine
import com.mobilecomputing.manual_data_logger.routing.LightStop
import com.mobilecomputing.manual_data_logger.routing.LightsCodec
import com.mobilecomputing.manual_data_logger.routing.LineCodec
import com.mobilecomputing.manual_data_logger.routing.LightWaits
import com.mobilecomputing.manual_data_logger.routing.PaceMeter
import com.mobilecomputing.manual_data_logger.routing.Route
import com.mobilecomputing.manual_data_logger.routing.RouteFollower
import com.mobilecomputing.manual_data_logger.routing.RoutingConfig
import com.mobilecomputing.manual_data_logger.routing.RunPlan
import com.mobilecomputing.manual_data_logger.routing.RunPlanner
import com.mobilecomputing.manual_data_logger.routing.RunRequest
import com.mobilecomputing.manual_data_logger.routing.StartupMeter
import com.mobilecomputing.manual_data_logger.routing.WithStartup
import com.mobilecomputing.manual_data_logger.routing.StreetGraph
import com.mobilecomputing.manual_data_logger.routing.fixedRoute
import com.mobilecomputing.manual_data_logger.routing.lightsAlong
import com.mobilecomputing.manual_data_logger.routing.timed
import com.mobilecomputing.manual_data_logger.sensing.Fix
import com.mobilecomputing.manual_data_logger.sensing.SensingSession
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * @property choosing true while the user places points on the map
 * @property running true from "Partir", until the route is erased
 * @property departed true once the runner has really set off, maybe before or after [departureMs]
 * @property points to go through, in order
 * @property passed how many of them the runner went through
 * @property route for a departure at [departureMs]. Null until it is worked out, or if it cannot be.
 * @property progress null before the departure
 * @property plannedSpeed what [route] was planned with, in metres per second: the chosen pace, then the real one
 * @property replanned true for a moment after the runner left the route or changed pace, and got another one
 * @property problem why there is no route
 * @property habit the name of the saved route being run again, which is followed as it is, never planned again
 */
data class RouteState(
    val choosing: Boolean = false,
    val running: Boolean = false,
    val departed: Boolean = false,
    val points: List<GeoPoint> = emptyList(),
    val passed: Int = 0,
    val loop: Boolean = false,
    val secondsPerKm: Int = 360,
    val route: Route? = null,
    val departureMs: Long = 0,
    val plannedSpeed: Double? = null,
    val progress: RouteProgress? = null,
    val replanned: Boolean = false,
    val busy: Boolean = false,
    val problem: RouteProblem? = null,
    val habit: String? = null
) {
    val speed: Double get() = 1000.0 / secondsPerKm
}

/** Why there is no route. Worded only when shown, by [text]. */
enum class RouteProblem { NO_POSITION, OFF_THE_MAP, NO_WAY }

/**
 * @property metres from the start of the route
 * @property pace measured, in metres per second. Null until enough of the run is known.
 */
class RouteProgress(
    val metres: Double,
    val ahead: Ahead,
    val isOff: Boolean,
    val hasArrived: Boolean,
    val pace: Double? = null
)

/** The route that the user is choosing, or following. Everything is worked out on the phone. */
class RouteViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(RouteState())
    val state: StateFlow<RouteState> = _state.asStateFlow()

    private var planner: Deferred<RunPlanner>? = null
    private var planning: Job? = null
    private var notice: Job? = null

    private var cycles: LightWaits = CycleWaits(emptyList()) // what the lights do
    private var waits: LightWaits = cycles // what the runner loses there, setting off included
    private val startup = StartupMeter() // kept from one run to the next, until the app is closed
    private var follower: RouteFollower? = null
    private var reached = emptyList<Double>() // how far along the route each point still to reach is
    private var home: GeoPoint? = null // where a loop ends
    private var pace = PaceMeter() // of this run, kept when the route is planned again
    private var plannedAtMs = 0L

    init {
        viewModelScope.launch {
            SensingSession.state.map { it.fix }.distinctUntilChanged().collect { fix -> fix?.let(::follow) }
        }
    }

    /** To choose a first route, or to change the one being followed. The points already reached are dropped. */
    fun choose() {
        if (_state.value.progress?.hasArrived == true || _state.value.habit != null) clear()
        follower = null
        change {
            it.copy(choosing = true, points = it.points.drop(it.passed), passed = 0, progress = null, replanned = false)
        }
    }

    fun addPoint(latitude: Double, longitude: Double) =
        change { it.copy(points = it.points + GeoPoint(latitude, longitude)) }

    fun removeLastPoint() = change { it.copy(points = it.points.dropLast(1)) }

    fun setLoop(loop: Boolean) = change { it.copy(loop = loop) }

    fun changePace(bySeconds: Int) =
        change { it.copy(secondsPerKm = (it.secondsPerKm + bySeconds).coerceIn(PACES)) }

    /** Plans again, since the waits depend on the moment of the departure, and the user may have moved. */
    fun leaveNow() = change { it.copy(choosing = false) }

    /** Changing one's mind about a run under way must not lose it. */
    fun stopChoosing() {
        val state = _state.value
        if (!state.choosing) return
        if (state.running && state.route != null) leaveNow() else clear()
    }

    /**
     * Follows a saved route as it was recorded or planned, with the waits foreseen at the lights it goes across, from
     * the best moment to leave in the next minute.
     */
    fun runSaved(saved: RunRoute) {
        clear()
        val line = LineCodec.decode(saved.line)
        if (line.size < 2) return
        pace = PaceMeter()
        _state.update { it.copy(running = true, busy = true, habit = saved.name) }
        planning = viewModelScope.launch {
            val crossings = AppDatabase.getDatabase(getApplication()).crossingDao().getAllFlow().first()
            loadWaits()
            val speed = _state.value.speed
            val (departureMs, route) = withContext(Dispatchers.Default) {
                val route = fixedRoute(line, saved.lightsOn(line, crossings))
                Departure.best(GpsClock.nowMs(), { timed(route, it, speed, waits) }, { it })!!
            }
            plannedAtMs = departureMs
            _state.update { it.copy(busy = false, plannedSpeed = speed, route = route, departureMs = departureMs) }
            startFollowing(route, reached = emptyList())
        }
    }

    /** Forgets the route, but not the pace. */
    fun clear() {
        planning?.cancel()
        follower = null
        home = null
        _state.update { RouteState(secondsPerKm = it.secondsPerKm) }
    }

    private fun change(edit: (RouteState) -> RouteState) {
        planning?.cancel()
        _state.update { edit(it).copy(busy = false, problem = null) }
        val asked = _state.value
        val goingHome = asked.running && asked.loop // even with no other point left
        if (asked.points.isEmpty() && !goingHome) {
            _state.update { it.copy(route = null) }
            return
        }
        val fix = SensingSession.state.value.fix ?: return fail(RouteProblem.NO_POSITION)
        if (!asked.running) {
            home = fix.place // a loop changed on the way still ends where it started
            pace = PaceMeter()
        }
        // At "Start", the best moment to leave in the next minute.
        val search = !asked.choosing && !asked.running
        plan(RunRequest(fix.place, stops(asked)), asked, search) { plan, departureMs ->
            when (plan) {
                is RunPlan.Found -> {
                    show(plan, departureMs)
                    if (!asked.choosing) {
                        _state.update { it.copy(running = true, departed = asked.running && it.departed) }
                        startFollowing(plan.route, plan.reached)
                    }
                }
                RunPlan.OffTheMap -> fail(RouteProblem.OFF_THE_MAP)
                RunPlan.NoWay -> fail(RouteProblem.NO_WAY)
            }
        }
    }

    /** The places still to go through. */
    private fun stops(state: RouteState): List<GeoPoint> =
        state.points.drop(state.passed) + if (state.loop) listOfNotNull(home) else emptyList()

    private fun plan(
        request: RunRequest,
        asked: RouteState,
        searchDeparture: Boolean = false,
        onDone: (RunPlan, Long) -> Unit
    ) {
        _state.update { it.copy(busy = true) }
        planning = viewModelScope.launch {
            val planner = planner()
            loadWaits()
            val nowMs = GpsClock.nowMs()
            // Once the runner has set off, how fast they really go.
            val speed = pace.speed?.takeIf { asked.running } ?: asked.speed
            val (departureMs, plan) = withContext(Dispatchers.Default) {
                if (!searchDeparture) nowMs to planner.plan(request, nowMs, speed, waits)
                else Departure.best(nowMs, { planner.plan(request, it, speed, waits) }, { (it as? RunPlan.Found)?.route })!!
            }
            _state.update { it.copy(busy = false, plannedSpeed = speed) }
            plannedAtMs = departureMs
            onDone(plan, departureMs)
        }
    }

    private suspend fun loadWaits() {
        cycles = CycleWaits(CycleDownload.get(getApplication()).cycles.first().orEmpty().values.toList())
        waits = WithStartup(cycles, startup.seconds)
    }

    private fun show(plan: RunPlan.Found, departureMs: Long) =
        _state.update { it.copy(route = plan.route, departureMs = departureMs) }

    /** Back to choosing, where the problem is shown. */
    private fun fail(problem: RouteProblem) =
        _state.update { it.copy(choosing = true, route = null, busy = false, problem = problem) }

    private fun startFollowing(route: Route, reached: List<Double>) {
        follower = RouteFollower(route)
        this.reached = reached
        SensingSession.state.value.fix?.let(::follow)
    }

    private fun follow(fix: Fix) {
        val follower = follower ?: return
        if (_state.value.progress?.hasArrived == true) return
        val before = follower.metres
        follower.onPosition(fix.elapsedMs, fix.place, fix.accuracy.toDouble())
        pace.onFix(fix.elapsedMs, fix.speed?.toDouble())
        startup.onFix(GpsClock.nowMs(), fix.speed?.toDouble(), greenAhead(follower))
        val measured = pace.speed
        val justReached = reached.count { it > before && it <= follower.metres }
        val nowMs = GpsClock.nowMs()
        val leaving = !_state.value.departed &&
            ((fix.speed ?: 0f) >= RoutingConfig.MIN_MOVING_SPEED || follower.metres >= RoutingConfig.DEPARTED_M)
        // The waits were foreseen for this departure: leaving at another time, they no longer hold.
        val leftOffTime = leaving && abs(nowMs - _state.value.departureMs) > RoutingConfig.DEPARTURE_OFF_MS
        _state.update {
            it.copy(
                passed = (it.passed + justReached).coerceAtMost(it.points.size),
                departed = it.departed || leaving,
                progress = RouteProgress(
                    metres = follower.metres,
                    ahead = follower.ahead(
                        if (it.departed || leaving) nowMs else maxOf(nowMs, it.departureMs),
                        measured ?: it.plannedSpeed ?: it.speed,
                        waits
                    ),
                    isOff = follower.isOff,
                    hasArrived = follower.hasArrived,
                    pace = measured
                )
            )
        }
        // A saved run is followed as it is: off it, the runner gets back to it, and the waits ahead follow their pace.
        if (_state.value.busy || _state.value.habit != null) return
        val planned = _state.value.plannedSpeed
        val paceChanged = measured != null && planned != null && PaceMeter.differs(measured, planned) &&
            GpsClock.nowMs() - plannedAtMs >= RoutingConfig.PACE_REPLAN_MS
        if (follower.isOff || paceChanged || leftOffTime) replan(fix, follower)
    }

    /** When the light the runner may be waiting at turns green, if they are just before it and its cycle is known. */
    private fun greenAhead(follower: RouteFollower): Long? {
        val light = follower.route.lights.firstOrNull { it.metres > follower.metres - RoutingConfig.LOOK_BACK_M }
            ?.takeIf { it.metres - follower.metres <= RoutingConfig.STARTUP_LIGHT_M } ?: return null
        val nowMs = GpsClock.nowMs()
        val wait = cycles.secondsAt(light.lightId, nowMs)?.takeIf { it > 0 } ?: return null
        return nowMs + (wait * 1000).toLong()
    }

    /** From where the runner is now, through the points still to reach. Until it works, the old route stays. */
    private fun replan(fix: Fix, old: RouteFollower) {
        val state = _state.value
        val request = RunRequest(
            start = fix.place,
            points = stops(state).ifEmpty { listOf(old.route.line.last()) },
            course = fix.course?.toDouble()?.takeIf { (fix.speed ?: 0f) >= MIN_SPEED_FOR_COURSE }
        )
        plan(request, state) { plan, departureMs ->
            if (plan !is RunPlan.Found) return@plan // tried again at the next position
            show(plan, departureMs)
            startFollowing(plan.route, plan.reached)
            notice?.cancel()
            notice = viewModelScope.launch {
                _state.update { it.copy(replanned = true) }
                delay(NOTICE_MS)
                _state.update { it.copy(replanned = false) }
            }
        }
    }

    private val Fix.place get() = GeoPoint(latitude, longitude)

    /** The streets take a moment to read, so only once, and only if the user wants a route. */
    private suspend fun planner(): RunPlanner {
        val loading = planner ?: viewModelScope.async(Dispatchers.Default) {
            getApplication<Application>().assets.open("pohang_streets.tsv").bufferedReader()
                .useLines { RunPlanner(StreetGraph.parseTsv(it)) }
        }.also { planner = it }
        return loading.await()
    }

    private companion object {
        val PACES = 180..900 // seconds per km, from a fast runner to a slow walker
        const val MIN_SPEED_FOR_COURSE = 1f // m/s: slower, GPS does not know the direction
        const val NOTICE_MS = 8_000L
    }
}

/** The lights [line], the line of this route, goes across: kept with a planned route, found from it for a recorded run. */
fun RunRoute.lightsOn(line: List<GeoPoint>, crossings: List<Crossing>): List<LightStop> =
    lights?.let(LightsCodec::decode) ?: lightsAlong(line, crossings.lightLines())

/** The crossings with a light, as the planner of a saved run sees them. */
fun List<Crossing>.lightLines(): List<LightLine> =
    filter { it.hasSignal }.map { LightLine(it.id, GeoPoint(it.latA, it.lonA), GeoPoint(it.latB, it.lonB)) }
