package com.mobilecomputing.manual_data_logger.routing

/** What is left of a route: [seconds] running and waiting, and the [lights] with the waits expected from now on. */
class Ahead(val metres: Double, val seconds: Double, val lights: List<LightStop>)

/**
 * Where the runner is along a [route], from one position to the next. A route can use the same street twice, so each
 * position is looked for near the previous one.
 */
class RouteFollower(val route: Route) {
    var metres = 0.0
        private set

    /** True once the runner has been away from the route for long enough to be sure. */
    var isOff = false
        private set

    val hasArrived: Boolean get() = metres >= route.metres - RoutingConfig.ARRIVED_M

    private var lastMs: Long? = null
    private var awaySinceMs: Long? = null

    /** @param accuracy in metres */
    fun onPosition(atMs: Long, point: GeoPoint, accuracy: Double) {
        if (accuracy > RoutingConfig.MAX_ACCURACY_M) return
        val seconds = lastMs?.let { (atMs - it) / 1000.0 } ?: 0.0
        val reach = maxOf(RoutingConfig.LOOK_AHEAD_M, seconds * RoutingConfig.MAX_SPEED)
        val place = route.line.closestTo(point)
            .filter { it.metres in metres - RoutingConfig.LOOK_BACK_M..metres + reach }
            .filter { it.distance <= RoutingConfig.OFF_ROUTE_M + accuracy }
            // Out and back on the same street, both ways are as close: people seldom jump ahead, and hardly go back.
            .minByOrNull { it.distance + if (it.metres < metres) (metres - it.metres) / 2 else (it.metres - metres) / 10 }
        lastMs = atMs
        if (place != null) {
            metres = place.metres
            awaySinceMs = null
            isOff = false
        } else {
            val since = awaySinceMs ?: atMs.also { awaySinceMs = it }
            isOff = atMs - since >= RoutingConfig.OFF_ROUTE_MS
        }
    }

    /** The waits change as soon as the runner is not where and when the plan expected. */
    fun ahead(nowMs: Long, speed: Double, waits: LightWaits): Ahead {
        var at = metres
        var seconds = 0.0
        val lights = route.lights.filter { it.metres > metres }.map { light ->
            seconds += (light.metres - at) / speed
            at = light.metres
            val wait = waits.secondsAt(light.lightId, nowMs + (seconds * 1000).toLong())
            light.copy(waitSeconds = wait ?: RoutingConfig.UNKNOWN_WAIT_S, known = wait != null)
                .also { seconds += it.waitSeconds }
        }
        val left = (route.metres - metres).coerceAtLeast(0.0)
        return Ahead(left, seconds + (route.metres - at).coerceAtLeast(0.0) / speed, lights)
    }
}
