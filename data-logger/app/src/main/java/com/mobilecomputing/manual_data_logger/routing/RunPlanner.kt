package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.angleBetween

/**
 * What the runner asked for: to go through [points] in order. A loop ends with its start.
 *
 * @property course where the runner is heading, in degrees from true north, if they are running
 * @property crossed the light just crossed, if any
 */
data class RunRequest(
    val start: GeoPoint,
    val points: List<GeoPoint>,
    val course: Double? = null,
    val crossed: LightStop? = null
)

sealed interface RunPlan {
    /** @property reached how far along the route each point is */
    class Found(val route: Route, val reached: List<Double>) : RunPlan

    /** One of the places is too far from any known street. */
    data object OffTheMap : RunPlan
    data object NoWay : RunPlan
}

/**
 * Plans a whole run with [RoutePlanner], one part after the other: each starts where and when the one before ends.
 * The best run as a whole could differ a little, since a part does not know what comes next.
 */
class RunPlanner(private val graph: StreetGraph) {
    private val planner = RoutePlanner(graph)

    /** The way from the runner, [metres] along [street], to one end of it, on either side: [line] follows its middle. */
    private class Access(
        val street: Int,
        val metres: Double,
        val corners: Set<Int>,
        val line: List<GeoPoint>,
        val turnsBack: Boolean
    )

    /** @param speed in metres per second */
    fun plan(request: RunRequest, departureMs: Long, speed: Double, waits: LightWaits): RunPlan {
        val junctions = request.points.map { graph.nearestJunction(it) }
        val offTheMap = request.points.zip(junctions)
            .any { (point, junction) -> metresBetween(point, graph.junctions[junction]) > RoutingConfig.MAX_TO_STREET_M }
        val accesses = accesses(request)
        if (offTheMap || accesses == null) return RunPlan.OffTheMap

        return accesses
            .mapNotNull { access -> planFrom(access, junctions, request, departureMs, speed, waits)?.let { access to it } }
            .minByOrNull { (access, plan) ->
                plan.route.seconds + if (access.turnsBack) RoutingConfig.TURN_BACK_S else 0.0
            }?.second ?: RunPlan.NoWay
    }

    /** Both ends of the street where the runner is. Null if they are far from any. */
    private fun accesses(request: RunRequest): List<Access>? {
        val (street, place) = graph.streets.indices
            .map { i -> i to graph.streets[i].line.closestTo(request.start).minBy { it.distance } }
            .minBy { (_, place) -> place.distance }
        if (place.distance > RoutingConfig.MAX_TO_STREET_M) return null
        val (toStart, toEnd) = graph.streets[street].line.cutAt(place.metres)
        return listOf(true to toStart.asReversed(), false to toEnd).map { (atStart, line) ->
            val ahead = line.zipWithNext(::offset).firstOrNull { it.length > 1 }?.bearing
            val turnsBack = request.course != null && ahead != null && angleBetween(request.course, ahead) > 90
            Access(street, place.metres, graph.cornersBeside(street, atStart), listOf(request.start) + line, turnsBack)
        }
    }

    private fun planFrom(
        access: Access, junctions: List<Int>, request: RunRequest, departureMs: Long, speed: Double, waits: LightWaits
    ): RunPlan.Found? {
        var corners: Iterable<Int> = access.corners
        var metres = access.line.metres()
        var seconds = metres / speed
        val visited = mutableListOf<Int>()
        val line = access.line.toMutableList()
        val lights = mutableListOf<LightStop>()
        val reached = mutableListOf<Double>()
        val drawn = mutableListOf<GeoPoint>()
        val marks = mutableListOf(0.0 to 0.0)
        for (to in junctions) {
            val crossed = (lights.lastOrNull() ?: request.crossed?.copy(metres = 0.0))
                ?.takeIf { metres - it.metres <= RoutingConfig.SAME_CROSSING_M }
            val part = planner.plan(corners, to, departureMs + (seconds * 1000).toLong(), speed, waits, crossed = crossed)
                ?: return null
            if (drawn.isEmpty()) {
                // Drawn on the side of the street of the first corner, the one the runner gets to.
                drawn += graph.access(request.start, access.street, access.metres, part.corners.first())
                marks += metres to drawn.metres()
            }
            val drawnMetres = marks.last().second
            marks += part.drawn.marks.drop(1).map { (along, drawnAlong) -> along + metres to drawnAlong + drawnMetres }
            drawn += part.drawn.line.drop(1)
            visited += part.corners.drop(if (visited.isEmpty()) 0 else 1)
            line += part.line
            lights += part.lights.map { it.copy(metres = it.metres + metres) }
            metres += part.metres
            seconds += part.seconds
            reached += metres
            corners = listOf(part.corners.last())
        }
        // The last point is rarely at a junction either: the end is counted in a straight line.
        val toEnd = metresBetween(line.last(), request.points.last())
        line += request.points.last()
        marks += metres + toEnd to marks.last().second + metresBetween(drawn.last(), request.points.last())
        drawn += request.points.last()
        return RunPlan.Found(
            Route(visited, line, metres + toEnd, seconds + toEnd / speed, lights, Drawn(drawn, marks)), reached
        )
    }
}
