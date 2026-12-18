package com.mobilecomputing.manual_data_logger.routing

/**
 * When to leave. The waits are foreseen for a precise departure time, so a few seconds at the start can save a red light
 * later on. Waiting at the start counts as plain time, waiting at the lights as much as the planner makes it count.
 */
object Departure {
    /**
     * Tries leaving from [fromMs] to [RoutingConfig.START_WINDOW_S] later, every [RoutingConfig.START_STEP_S].
     * A later departure is kept only if it saves at least [RoutingConfig.START_GAIN_S].
     */
    fun <P> best(fromMs: Long, plan: (departureMs: Long) -> P?, route: (P) -> Route?): Pair<Long, P>? {
        var best: Triple<Long, P, Double>? = null
        var offset = 0.0
        while (offset <= RoutingConfig.START_WINDOW_S) {
            val departureMs = fromMs + (offset * 1000).toLong()
            val planned = plan(departureMs) ?: return best?.let { it.first to it.second }
            val found = route(planned)
            if (found == null) { // no route now means none later either
                return best?.let { it.first to it.second } ?: (departureMs to planned)
            }
            val lost = offset + found.seconds + (RoutingConfig.WAIT_WEIGHT - 1) * found.waitSeconds
            val gain = if (best == null) 0.0 else RoutingConfig.START_GAIN_S
            if (best == null || lost < best.third - gain) best = Triple(departureMs, planned, lost)
            offset += RoutingConfig.START_STEP_S
        }
        return best?.let { it.first to it.second }
    }
}
