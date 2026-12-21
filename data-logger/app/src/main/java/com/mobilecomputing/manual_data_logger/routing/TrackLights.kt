package com.mobilecomputing.manual_data_logger.routing

import kotlin.math.abs
import kotlin.math.max

/** A crossing with a light, from kerb [a] to kerb [b]. Its [id] is the one of its cycle. */
class LightLine(val id: String, val a: GeoPoint, val b: GeoPoint)

/**
 * The lights a recorded run went across, in order, [metres] from its start being the middle of the road.
 *
 * A recording follows no street of the map, so they are found from the line itself. Along the axis of a crossing, from
 * one kerb to the other, the run went from beyond one side of the middle to beyond the other side, while close to the
 * crossing along the road. Walking past on the pavement stays on one side. When in doubt, a light is missed rather
 * than invented.
 */
fun lightsAlong(line: List<GeoPoint>, lights: List<LightLine>): List<LightStop> {
    if (line.size < 2) return emptyList()
    val along = DoubleArray(line.size)
    for (i in 1 until line.size) along[i] = along[i - 1] + metresBetween(line[i - 1], line[i])

    val found = mutableListOf<LightStop>()
    for (light in lights) {
        val middle = GeoPoint((light.a.lat + light.b.lat) / 2, (light.a.lon + light.b.lon) / 2)
        val axis = offset(light.a, light.b)
        val length = axis.length.takeIf { it > 0 } ?: continue
        val ux = axis.x / length
        val uy = axis.y / length
        val beyond = max(RoutingConfig.TRACK_LIGHT_SIDE_M, RoutingConfig.TRACK_LIGHT_SIDE_SHARE * length)
        val reach = length / 2 + RoutingConfig.TRACK_LIGHT_ALONG_M
        var side = 0 // the last side the run was clearly on, while near the crossing
        var sideMetres = 0.0
        for (i in line.indices) {
            val point = line[i]
            // Most points are far from most lights: a cheap test first.
            if (abs(point.lat - middle.lat) > NEAR_DEGREES || abs(point.lon - middle.lon) > NEAR_DEGREES) {
                side = 0
                continue
            }
            val v = offset(middle, point)
            val across = v.x * ux + v.y * uy // from one kerb towards the other
            val byTheRoad = -v.x * uy + v.y * ux // along the road
            if (abs(byTheRoad) > RoutingConfig.TRACK_LIGHT_ALONG_M || abs(across) > reach) {
                side = 0
                continue
            }
            val now = when {
                across <= -beyond -> -1
                across >= beyond -> 1
                else -> continue
            }
            if (side == -now) found += LightStop(light.id, -1, (sideMetres + along[i]) / 2, 0.0, known = false)
            side = now
            sideMetres = along[i]
        }
    }
    found.sortBy { it.metres }
    // Back and forth over the middle, or both halves of a wide road: one wait.
    val kept = mutableListOf<LightStop>()
    for (stop in found) {
        val again = kept.lastOrNull { it.lightId == stop.lightId }
        if (again == null || stop.metres - again.metres > RoutingConfig.SAME_CROSSING_M) kept += stop
    }
    return kept
}

private const val NEAR_DEGREES = 0.001 // about 110 m north, 90 m east in Korea: more than any crossing and its reach

/** A saved run, to follow like a planned route. Its time and waits come from [timed]. */
fun fixedRoute(line: List<GeoPoint>, lights: List<LightStop>): Route =
    Route(emptyList(), line, line.metres(), 0.0, lights)

/**
 * A planned route as it is kept, to be followed as it is: along the line the map showed, on the pavements, with the
 * lights the planner found moved to their place on it. Lights and progress are then both measured along that one line.
 * [lightsAlong] would not find them again: the planner crosses where its streets do, set back from the crossings.
 */
fun Route.toSaved(): Route = fixedRoute(
    drawn.line,
    lights.map { it.copy(corner = -1, metres = drawnMetres(it.metres), waitSeconds = 0.0, known = false) }
        .sortedBy { it.metres }
)

/** [route] for a departure at [departureMs], at [speed] metres per second, with the waits foreseen at its lights. */
fun timed(route: Route, departureMs: Long, speed: Double, waits: LightWaits): Route {
    val ahead = RouteFollower(route).ahead(departureMs, speed, waits)
    return Route(route.corners, route.line, route.metres, ahead.seconds, ahead.lights, route.drawn)
}

/**
 * What is left of the route, from where the runner is, for a departure at [departureMs]: to choose when to set off
 * again after a pause, with [Departure.best].
 */
fun RouteFollower.rest(departureMs: Long, speed: Double, waits: LightWaits): Route {
    val ahead = ahead(departureMs, speed, waits)
    return Route(route.corners, route.line, ahead.metres, ahead.seconds, ahead.lights, route.drawn)
}
