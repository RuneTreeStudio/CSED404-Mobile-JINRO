package com.mobilecomputing.manual_data_logger.routing

import java.util.PriorityQueue

/**
 * A light on the way.
 *
 * @property corner the one reached by crossing
 * @property metres from the start of the route
 * @property waitSeconds what the runner should expect, a plain average if the cycle is not [known]
 */
data class LightStop(
    val lightId: String,
    val corner: Int,
    val metres: Double,
    val waitSeconds: Double,
    val known: Boolean
)

/**
 * @property corners where it goes, see [StreetGraph]
 * @property seconds running and waiting
 */
class Route(
    val corners: List<Int>,
    val line: List<GeoPoint>,
    val metres: Double,
    val seconds: Double,
    val lights: List<LightStop>
) {
    val waitSeconds: Double get() = lights.sumOf { it.waitSeconds }
}

/** What makes a route better than another one. */
data class Preferences(
    val waitWeight: Double = RoutingConfig.WAIT_WEIGHT,
    val maxDetour: Double = RoutingConfig.MAX_DETOUR
)

/**
 * Finds the route that costs the least, in seconds: the time to run along each street, longer for unpleasant ones, and
 * the wait at each light at the moment the runner gets there.
 *
 * It is Dijkstra's algorithm, sped up by how far the destination still is (A*). Arriving earlier at a light never means
 * leaving it later, so the best way to a corner stays the best whatever comes next. This is exact when only
 * time counts. With the weights of the streets, it is a good approximation: the cheapest way to a corner is kept, though
 * another one, less pleasant but faster, might have caught a green further on.
 */
class RoutePlanner(private val graph: StreetGraph) {

    /**
     * @param from corners to start from: all those of a junction, or just the one where the runner is
     * @param to the junction to reach
     * @param speed in metres per second
     * @param crossed the light just crossed, if any: the other half of its road is not waited for again
     */
    fun plan(
        from: Iterable<Int>,
        to: Int,
        departureMs: Long,
        speed: Double,
        waits: LightWaits,
        preferences: Preferences = Preferences(),
        crossed: LightStop? = null
    ): Route? {
        val shortest = shortest(from, to, departureMs, speed, waits, crossed) ?: return null
        val longest = shortest.metres * preferences.maxDetour
        // If the detour is too long, distance is made to count more and more.
        return DISTANCE_PRICES.firstNotNullOfOrNull { price ->
            search(from, to, departureMs, speed, waits, preferences.waitWeight, price, crossed)
                ?.takeIf { it.metres <= longest }
        } ?: shortest
    }

    /** The shortest route, whatever its streets. It does not cross at a light for nothing, but hardly avoids any. */
    fun shortest(
        from: Iterable<Int>,
        to: Int,
        departureMs: Long,
        speed: Double,
        waits: LightWaits,
        crossed: LightStop? = null
    ): Route? = search(from, to, departureMs, speed, waits, waitWeight = 1.0, distancePrice = 50.0, crossed = crossed)

    /** The best way known so far to a corner. */
    private class Visit(
        val corner: Int,
        val cost: Double,
        val seconds: Double,
        val metres: Double,
        val previous: Visit?,
        val arc: StreetGraph.Arc?,
        val light: LightStop?, // waited for just before this corner
        val lastLight: LightStop?
    )

    private class Queued(val visit: Visit, val estimate: Double)

    private fun search(
        from: Iterable<Int>,
        to: Int,
        departureMs: Long,
        speed: Double,
        waits: LightWaits,
        waitWeight: Double,
        distancePrice: Double, // added to the weight of every street
        crossed: LightStop?
    ): Route? {
        val goal = graph.junctions[to]
        val best = DoubleArray(graph.cornerCount) { Double.POSITIVE_INFINITY }
        val queue = PriorityQueue<Queued>(compareBy { it.estimate })
        fun reach(visit: Visit) {
            if (visit.cost >= best[visit.corner]) return
            best[visit.corner] = visit.cost
            val left = metresBetween(graph.position(visit.corner), goal) / speed
            queue += Queued(visit, visit.cost + left * (1 + distancePrice))
        }

        for (corner in from) reach(Visit(corner, 0.0, 0.0, 0.0, null, null, null, crossed?.copy(metres = 0.0)))
        while (true) {
            val visit = (queue.poll() ?: return null).visit
            if (visit.cost > best[visit.corner]) continue // a better way was found since
            if (graph.junctionOf(visit.corner) == to) return route(visit)

            for (arc in graph.arcsFrom(visit.corner)) {
                val running = arc.metres / speed
                val weight = distancePrice + (arc.street?.kind?.weight ?: 1.0)
                val light = (arc.crossing as? CrossingRule.AtLight)?.let { rule ->
                    val last = visit.lastLight
                    val justCrossed = last?.lightId == rule.lightId &&
                        visit.metres - last.metres <= RoutingConfig.SAME_CROSSING_M
                    if (justCrossed) {
                        null
                    } else {
                        val wait = waits.secondsAt(rule.lightId, departureMs + (visit.seconds * 1000).toLong())
                        LightStop(rule.lightId, arc.to, visit.metres, wait ?: RoutingConfig.UNKNOWN_WAIT_S, wait != null)
                    }
                }
                val wait = light?.waitSeconds ?: 0.0
                reach(
                    Visit(
                        corner = arc.to,
                        cost = visit.cost + running * weight + wait * waitWeight,
                        seconds = visit.seconds + running + wait,
                        metres = visit.metres + arc.metres,
                        previous = visit,
                        arc = arc,
                        light = light,
                        lastLight = light ?: visit.lastLight
                    )
                )
            }
        }
    }

    private fun route(last: Visit): Route {
        val visits = generateSequence(last) { it.previous }.toList().asReversed()
        val line = mutableListOf(graph.position(visits.first().corner))
        for (visit in visits) {
            val street = visit.arc?.street ?: continue
            val forward = street.from == graph.junctionOf(visit.previous!!.corner)
            line += (if (forward) street.line else street.line.asReversed()).drop(1)
        }
        return Route(visits.map { it.corner }, line, last.metres, last.seconds, visits.mapNotNull { it.light })
    }

    private companion object {
        val DISTANCE_PRICES = listOf(0.0, 0.5, 1.0, 2.0, 4.0, 8.0)
    }
}
