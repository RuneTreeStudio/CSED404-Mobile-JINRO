package com.mobilecomputing.manual_data_logger.routing

/**
 * What the screen shows of the route ahead, and when the runner is expected at its end.
 *
 * @property arrivalMs when the runner should be at the end of the route, wall clock
 */
class ShownAhead(val ahead: Ahead, val arrivalMs: Long)

/**
 * Keeps what is shown of the route ahead still enough to be read. Worked out again at each position, the waits jump by
 * a few seconds as GPS does, and a wait can even flip between nothing and a whole red when the arrival falls near the end
 * of a green. So the waits and the time of arrival are only taken again every [RoutingConfig.SHOWN_WAITS_MS], or at once
 * when a light is passed or the route changes. The distance left is always the latest.
 *
 * The light the runner is about to reach, within [RoutingConfig.STARTUP_LIGHT_M], takes each new wait: standing there,
 * they see it count down second by second.
 */
class SteadyAhead {
    private var kept: Ahead? = null
    private var keptAtMs = 0L
    private var arrivalMs = 0L
    private var route: Route? = null

    /** The next update shows the route ahead as it is then: after a pause, say. */
    fun reset() {
        kept = null
    }

    /**
     * @param fromMs the moment [live] counts from: now, or the departure while the runner has not left
     * @param metres where the runner is along [route]
     */
    fun update(nowMs: Long, fromMs: Long, route: Route, metres: Double, live: Ahead): ShownAhead {
        val last = kept
        if (last == null || route !== this.route || live.lights.size != last.lights.size ||
            nowMs - keptAtMs >= RoutingConfig.SHOWN_WAITS_MS
        ) {
            kept = live
            keptAtMs = nowMs
            arrivalMs = fromMs + (live.seconds * 1000).toLong()
            this.route = route
            return ShownAhead(live, arrivalMs)
        }
        val next = live.lights.firstOrNull() // as many lights as last has
        val lights = if (next != null && next.metres - metres <= RoutingConfig.STARTUP_LIGHT_M) {
            listOf(next) + last.lights.drop(1)
        } else {
            last.lights
        }
        val seconds = ((arrivalMs - nowMs) / 1000.0).coerceAtLeast(0.0)
        return ShownAhead(Ahead(live.metres, seconds, lights), arrivalMs)
    }
}
