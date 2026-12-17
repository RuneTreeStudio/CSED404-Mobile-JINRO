package com.mobilecomputing.manual_data_logger.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobilecomputing.manual_data_logger.data.cloud.CycleDownload
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.routing.CycleWaits
import com.mobilecomputing.manual_data_logger.routing.GeoPoint
import com.mobilecomputing.manual_data_logger.routing.Route
import com.mobilecomputing.manual_data_logger.routing.RunPlan
import com.mobilecomputing.manual_data_logger.routing.RunPlanner
import com.mobilecomputing.manual_data_logger.routing.RunRequest
import com.mobilecomputing.manual_data_logger.routing.StreetGraph
import com.mobilecomputing.manual_data_logger.sensing.SensingSession
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @property choosing true while the user places points on the map
 * @property points to go through, in order
 * @property route for a departure at [departureMs]. Null until it is worked out, or if it cannot be.
 * @property problem why there is no route
 */
data class RouteState(
    val choosing: Boolean = false,
    val points: List<GeoPoint> = emptyList(),
    val loop: Boolean = false,
    val secondsPerKm: Int = 360,
    val route: Route? = null,
    val departureMs: Long = 0,
    val busy: Boolean = false,
    val problem: String? = null
)

/** The route that the user is choosing, or following. Everything is worked out on the phone. */
class RouteViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(RouteState())
    val state: StateFlow<RouteState> = _state.asStateFlow()

    private var planner: Deferred<RunPlanner>? = null
    private var planning: Job? = null

    fun choose() = _state.update { it.copy(choosing = true) }

    fun addPoint(latitude: Double, longitude: Double) =
        change { it.copy(points = it.points + GeoPoint(latitude, longitude)) }

    fun removeLastPoint() = change { it.copy(points = it.points.dropLast(1)) }

    fun setLoop(loop: Boolean) = change { it.copy(loop = loop) }

    fun changePace(bySeconds: Int) =
        change { it.copy(secondsPerKm = (it.secondsPerKm + bySeconds).coerceIn(PACES)) }

    /** Plans again, since the waits depend on the moment of the departure, and the user may have moved. */
    fun leaveNow() = change { it.copy(choosing = false) }

    /** Forgets the route, but not the pace. */
    fun clear() {
        planning?.cancel()
        _state.update { RouteState(secondsPerKm = it.secondsPerKm) }
    }

    private fun change(edit: (RouteState) -> RouteState) {
        planning?.cancel()
        _state.update { edit(it).copy(busy = false, problem = null) }
        val asked = _state.value
        if (asked.points.isEmpty()) {
            _state.update { it.copy(route = null) }
            return
        }
        val fix = SensingSession.state.value.fix ?: return fail("Votre position n'est pas encore connue.")
        val request = RunRequest(GeoPoint(fix.latitude, fix.longitude), asked.points, asked.loop)

        _state.update { it.copy(busy = true) }
        planning = viewModelScope.launch {
            val planner = planner()
            val cycles = CycleDownload.get(getApplication()).cycles.first().orEmpty()
            val departureMs = GpsClock.nowMs()
            val plan = withContext(Dispatchers.Default) {
                planner.plan(request, departureMs, 1000.0 / asked.secondsPerKm, CycleWaits(cycles.values.toList()))
            }
            when (plan) {
                is RunPlan.Found ->
                    _state.update { it.copy(route = plan.route, departureMs = departureMs, busy = false) }
                RunPlan.OffTheMap -> fail("Un des points, ou vous, êtes trop loin des rues connues.")
                RunPlan.NoWay -> fail("Aucun chemin trouvé jusqu'à ce point.")
            }
        }
    }

    /** Back to choosing, where the problem is shown. */
    private fun fail(problem: String) =
        _state.update { it.copy(choosing = true, route = null, busy = false, problem = problem) }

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
    }
}
