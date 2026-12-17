package com.mobilecomputing.manual_data_logger.routing

/** What the runner asked for: to go through [points] in order, then back to [start] if it is a [loop]. */
data class RunRequest(val start: GeoPoint, val points: List<GeoPoint>, val loop: Boolean)

sealed interface RunPlan {
    class Found(val route: Route) : RunPlan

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

    /** @param speed in metres per second */
    fun plan(request: RunRequest, departureMs: Long, speed: Double, waits: LightWaits): RunPlan {
        val places = listOf(request.start) + request.points + if (request.loop) listOf(request.start) else emptyList()
        val junctions = places.map { graph.nearestJunction(it) }
        val offTheMap = places.zip(junctions)
            .any { (place, junction) -> metresBetween(place, graph.junctions[junction]) > RoutingConfig.MAX_TO_STREET_M }
        if (offTheMap) return RunPlan.OffTheMap

        // The runner is rarely at a junction: the way to the first one counts too, in a straight line.
        val toFirst = metresBetween(request.start, graph.junctions[junctions.first()])
        var corners: Iterable<Int> = graph.cornersOf(junctions.first())
        var metres = toFirst
        var seconds = toFirst / speed
        val visited = mutableListOf<Int>()
        val line = mutableListOf(request.start)
        val lights = mutableListOf<LightStop>()
        for (to in junctions.drop(1)) {
            val crossed = lights.lastOrNull()?.takeIf { metres - it.metres <= RoutingConfig.SAME_CROSSING_M }
            val part = planner.plan(corners, to, departureMs + (seconds * 1000).toLong(), speed, waits, crossed = crossed)
                ?: return RunPlan.NoWay
            visited += part.corners.drop(if (visited.isEmpty()) 0 else 1)
            line += part.line
            lights += part.lights.map { it.copy(metres = it.metres + metres) }
            metres += part.metres
            seconds += part.seconds
            corners = listOf(part.corners.last())
        }
        if (request.loop) {
            line += request.start
            metres += toFirst
            seconds += toFirst / speed
        }
        return RunPlan.Found(Route(visited, line, metres, seconds, lights))
    }
}
