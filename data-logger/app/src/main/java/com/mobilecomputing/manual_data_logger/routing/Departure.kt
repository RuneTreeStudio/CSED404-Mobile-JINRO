package com.mobilecomputing.manual_data_logger.routing

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * When to leave. The waits are foreseen for a precise departure time, so a few seconds at the start can save a red light
 * later on. Waiting at the start counts as plain time, waiting at the lights as much as the planner makes it count.
 */
object Departure {
    /**
     * Tries leaving from [fromMs] to a whole cycle later, every [RoutingConfig.START_STEP_S]: then the first light is
     * met at each point of its cycle, and the others with it. A later departure is kept only if it saves at least
     * [RoutingConfig.START_GAIN_S].
     *
     * @param cycleSeconds the longest cycle of the lights of a route, if any is known
     */
    fun <P> best(
        fromMs: Long,
        plan: (departureMs: Long) -> P?,
        cycleSeconds: (Route) -> Double? = { null },
        route: (P) -> Route?
    ): Pair<Long, P>? {
        var best: Triple<Long, P, Double>? = null
        var offset = 0.0
        var window = RoutingConfig.START_WINDOW_S
        while (offset <= window) {
            val departureMs = fromMs + (offset * 1000).toLong()
            val planned = plan(departureMs) ?: return best?.let { it.first to it.second }
            val found = route(planned)
            if (found == null) { // no route now means none later either
                return best?.let { it.first to it.second } ?: (departureMs to planned)
            }
            if (best == null) {
                window = (cycleSeconds(found) ?: 0.0)
                    .coerceIn(RoutingConfig.START_WINDOW_S, RoutingConfig.MAX_START_WINDOW_S)
            }
            val lost = offset + found.seconds + (RoutingConfig.WAIT_WEIGHT - 1) * found.waitSeconds
            val gain = if (best == null) 0.0 else RoutingConfig.START_GAIN_S
            if (best == null || lost < best.third - gain) best = Triple(departureMs, planned, lost)
            offset += RoutingConfig.START_STEP_S
        }
        return best?.let { it.first to it.second }
    }

    /**
     * The best times to leave between [fromMs] and [toMs], for a runner who does something else meanwhile: waiting at
     * the start no longer counts, so the fewest seconds at the lights, then the quickest run, then the soonest.
     *
     * The route found at [fromMs] is timed every [RoutingConfig.START_STEP_S], which is quick even over a day. The best
     * [RoutingConfig.SLOTS] times, a minute apart at least, are then planned again, since another route may do better.
     *
     * @param retime the same route, for another departure
     * @return the best first. Only the plan at [fromMs] if it has no route.
     */
    fun <P> within(
        fromMs: Long,
        toMs: Long,
        plan: (departureMs: Long) -> P?,
        retime: (Route, departureMs: Long) -> Route,
        route: (P) -> Route?
    ): List<Pair<Long, P>> {
        val first = plan(fromMs) ?: return emptyList()
        val firstRoute = route(first) ?: return listOf(fromMs to first)
        val stepMs = (RoutingConfig.START_STEP_S * 1000).toLong()
        val timed = (fromMs..toMs step stepMs).map { it to retime(firstRoute, it) }.sortedWith(order { it })
        val picked = mutableListOf<Long>()
        for ((ms, _) in timed) {
            if (picked.size == RoutingConfig.SLOTS) break
            if (picked.none { abs(it - ms) < RoutingConfig.SLOTS_APART_MS }) picked += ms
        }
        return picked
            .mapNotNull { ms -> plan(ms)?.let { planned -> route(planned)?.let { Triple(ms, planned, it) } } }
            .sortedWith(order { it.first to it.third })
            .map { it.first to it.second }
    }

    private fun <T> order(key: (T) -> Pair<Long, Route>): Comparator<T> =
        compareBy<T>({ key(it).second.waitSeconds.roundToInt() }, { key(it).second.seconds }, { key(it).first })
}
