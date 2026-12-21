package com.mobilecomputing.manual_data_logger.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobilecomputing.manual_data_logger.data.cloud.CycleDownload
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.RunKind
import com.mobilecomputing.manual_data_logger.data.db.RunRecord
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
import com.mobilecomputing.manual_data_logger.routing.RunTrace
import com.mobilecomputing.manual_data_logger.routing.SteadyAhead
import com.mobilecomputing.manual_data_logger.routing.TraceCodec
import com.mobilecomputing.manual_data_logger.routing.rest
import com.mobilecomputing.manual_data_logger.routing.StartupMeter
import com.mobilecomputing.manual_data_logger.routing.WithStartup
import com.mobilecomputing.manual_data_logger.routing.StreetGraph
import com.mobilecomputing.manual_data_logger.routing.fixedRoute
import com.mobilecomputing.manual_data_logger.routing.lightsAlong
import com.mobilecomputing.manual_data_logger.routing.timed
import com.mobilecomputing.manual_data_logger.sensing.Fix
import com.mobilecomputing.manual_data_logger.sensing.SensingSession
import kotlinx.coroutines.CoroutineScope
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
 * @property habitId the id of that route
 * @property paused true while the runner stopped following, for a drink say: nothing is followed or planned meanwhile
 * @property doneMetres run on the routes followed before [route], since the start: each new plan starts where the runner is
 * @property runId the run kept once the route is finished, to show its pace; null if it was too short to keep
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
    val habit: String? = null,
    val habitId: Long? = null,
    val paused: Boolean = false,
    val doneMetres: Double = 0.0,
    val runId: Long? = null
) {
    val speed: Double get() = 1000.0 / secondsPerKm
}

/** Why there is no route. Worded only when shown, by [text]. */
enum class RouteProblem { NO_POSITION, OFF_THE_MAP, NO_WAY }

/**
 * @property metres from the start of the route
 * @property ahead as the screen shows it: its waits are taken again only every few seconds, see [SteadyAhead]
 * @property pace measured, in metres per second. Null until enough of the run is known.
 * @property arrivalMs when the runner should be at the end, wall clock, as steady as [ahead]
 */
class RouteProgress(
    val metres: Double,
    val ahead: Ahead,
    val isOff: Boolean,
    val hasArrived: Boolean,
    val pace: Double? = null,
    val arrivalMs: Long = 0
)

/**
 * The route that the user is choosing, or following. Everything is worked out on the phone.
 *
 * A route followed is recorded too, from the countdown to the best moment to leave until its end, and kept as a run
 * for its pace: see [SensingSession.startRouteRun].
 */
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
    private val steady = SteadyAhead()
    private var departFrom = 0.0 // metres along the route where the runner sets off: its start, or where they resumed
    private val runs = AppDatabase.getDatabase(application).runRecordDao()
    private var recordingRun = false
    private var runStartedAt = 0L // by GpsClock
    private var runNumber = 0 // so that a run kept late does not land on the next one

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
        _state.update { it.copy(running = true, busy = true, habit = saved.name, habitId = saved.id) }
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

    /** Forgets the route, but not the pace. A run under way is kept as it is. */
    fun clear() {
        finishRun(arrived = false)?.let { viewModelScope.launch { runs.insert(it) } }
        planning?.cancel()
        follower = null
        home = null
        steady.reset()
        _state.update { RouteState(secondsPerKm = it.secondsPerKm) }
    }

    /** Stops following for a while: the waits foreseen will no longer hold, so nothing is shown or planned until [resume]. */
    fun pause() {
        val state = _state.value
        if (!state.running || state.busy || state.paused || state.progress?.hasArrived == true) return
        _state.update { it.copy(paused = true) }
        SensingSession.pauseRouteRun()
    }

    /**
     * Times the rest of the route again from where the runner is, with a countdown to the best moment to leave, as at the
     * start. A planned route is planned again from there; a saved one is followed as it is.
     */
    fun resume() {
        val state = _state.value
        if (!state.paused) return
        _state.update { it.copy(paused = false) }
        SensingSession.resumeRouteRun()
        steady.reset()
        val follower = follower ?: return
        val fix = SensingSession.state.value.fix ?: return // followed on from the next position, without a countdown
        if (state.habit != null) restartSaved(follower, fix) else replan(fix, follower, restart = true)
    }

    /** A saved route goes on from the place on it nearest the runner, at the best moment in the next minute. */
    private fun restartSaved(follower: RouteFollower, fix: Fix) {
        follower.onPosition(fix.elapsedMs, fix.place, fix.accuracy.toDouble())
        val state = _state.value
        val speed = pace.speed ?: state.plannedSpeed ?: state.speed
        val (departureMs, _) = Departure.best(GpsClock.nowMs(), { follower.rest(it, speed, waits) }, { it })!!
        departFrom = follower.metres
        _state.update { it.copy(departed = false, departureMs = departureMs) }
        SensingSession.waitToLeave()
        follow(fix)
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
        if (!recordingRun) startRun()
        follower = RouteFollower(route)
        this.reached = reached
        departFrom = 0.0
        SensingSession.state.value.fix?.let(::follow)
    }

    private fun follow(fix: Fix) {
        val follower = follower ?: return
        val current = _state.value
        if (current.progress?.hasArrived == true || current.paused) return
        val before = follower.metres
        follower.onPosition(fix.elapsedMs, fix.place, fix.accuracy.toDouble())
        pace.onFix(fix.elapsedMs, fix.speed?.toDouble())
        startup.onFix(GpsClock.nowMs(), fix.speed?.toDouble(), greenAhead(follower))
        val measured = pace.speed
        val justReached = reached.count { it > before && it <= follower.metres }
        val nowMs = GpsClock.nowMs()
        val leaving = !current.departed && ((fix.speed ?: 0f) >= RoutingConfig.MIN_MOVING_SPEED ||
            follower.metres - departFrom >= RoutingConfig.DEPARTED_M)
        // The waits were foreseen for this departure: leaving at another time, they no longer hold.
        val leftOffTime = leaving && abs(nowMs - current.departureMs) > RoutingConfig.DEPARTURE_OFF_MS
        val fromMs = if (current.departed || leaving) nowMs else maxOf(nowMs, current.departureMs)
        val live = follower.ahead(fromMs, measured ?: current.plannedSpeed ?: current.speed, waits)
        val shown = steady.update(nowMs, fromMs, follower.route, follower.metres, live)
        if (leaving) SensingSession.setOff()
        _state.update {
            it.copy(
                passed = (it.passed + justReached).coerceAtMost(it.points.size),
                departed = it.departed || leaving,
                progress = RouteProgress(
                    metres = follower.metres,
                    ahead = shown.ahead,
                    isOff = follower.isOff,
                    hasArrived = follower.hasArrived,
                    pace = measured,
                    arrivalMs = shown.arrivalMs
                )
            )
        }
        if (follower.hasArrived && current.progress?.hasArrived != true) keepFinishedRun()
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

    /**
     * From where the runner is now, through the points still to reach. Until it works, the old route stays.
     *
     * @param restart after a pause: with a countdown to the best moment to set off again, rather than right away
     */
    private fun replan(fix: Fix, old: RouteFollower, restart: Boolean = false) {
        val state = _state.value
        val done = old.metres // the new route starts there
        val request = RunRequest(
            start = fix.place,
            points = stops(state).ifEmpty { listOf(old.route.line.last()) },
            course = fix.course?.toDouble()?.takeIf { (fix.speed ?: 0f) >= MIN_SPEED_FOR_COURSE }
        )
        plan(request, state, searchDeparture = restart) { plan, departureMs ->
            if (plan !is RunPlan.Found) return@plan // tried again at the next position
            show(plan, departureMs)
            _state.update { it.copy(doneMetres = it.doneMetres + done, departed = it.departed && !restart) }
            if (restart) SensingSession.waitToLeave()
            startFollowing(plan.route, plan.reached)
            if (restart) return@plan
            notice?.cancel()
            notice = viewModelScope.launch {
                _state.update { it.copy(replanned = true) }
                delay(NOTICE_MS)
                _state.update { it.copy(replanned = false) }
            }
        }
    }

    /** From the countdown to the best moment to leave, which starts at once. */
    private fun startRun() {
        recordingRun = true
        runNumber++
        runStartedAt = GpsClock.nowMs()
        SensingSession.startRouteRun()
        SensingSession.waitToLeave()
    }

    /** At the end of the route: the run is kept, and its pace can be shown at once. */
    private fun keepFinishedRun() {
        val record = finishRun(arrived = true) ?: return
        val number = runNumber
        viewModelScope.launch {
            val id = runs.insert(record)
            if (number == runNumber) _state.update { it.copy(runId = id) }
        }
    }

    /** The run under way as it is to be kept, or null if there is none, or it is too short to say anything. */
    private fun finishRun(arrived: Boolean): RunRecord? {
        if (!recordingRun) return null
        recordingRun = false
        val trace = SensingSession.finishRouteRun() ?: return null
        if (trace.metres < RoutingConfig.MIN_RUN_M) return null
        val state = _state.value
        return runRecord(trace, state.habitId, state.habit, arrived)
    }

    private fun runRecord(trace: RunTrace, habitId: Long?, habit: String?, arrived: Boolean) = RunRecord(
        kind = if (habit != null) RunKind.SAVED else RunKind.PLANNED,
        routeId = habitId,
        routeName = habit,
        startedAt = runStartedAt,
        metres = trace.metres,
        durationMs = trace.durationMs,
        arrived = arrived,
        trace = TraceCodec.encode(trace.samples),
        cuts = TraceCodec.encodeCuts(trace.cuts),
        startWaits = TraceCodec.encodeSpans(trace.startWaits)
    )

    /** The activity is gone for good, and the route with it: the run is kept all the same. */
    override fun onCleared() {
        val record = finishRun(arrived = false) ?: return
        CoroutineScope(Dispatchers.IO).launch { runs.insert(record) }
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
