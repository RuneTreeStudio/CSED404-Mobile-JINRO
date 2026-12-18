package com.mobilecomputing.manual_data_logger.routing

/**
 * How fast the runner really goes, from GPS speeds while they move. The stops at lights are left out, since the
 * planner counts the waits apart.
 *
 * The median, so that a jump of GPS does not pull it, over the last [RoutingConfig.PACE_WINDOW_MS].
 */
class PaceMeter {
    private val moving = ArrayDeque<Pair<Long, Double>>() // time, metres per second

    /** @param speed in metres per second, null if GPS does not say */
    fun onFix(atMs: Long, speed: Double?) {
        while (moving.isNotEmpty() && moving.first().first < atMs - RoutingConfig.PACE_WINDOW_MS) moving.removeFirst()
        if (speed == null || speed < RoutingConfig.MIN_MOVING_SPEED || speed > RoutingConfig.MAX_SPEED) return
        moving.addLast(atMs to speed)
    }

    /** In metres per second, or null until enough of the run is known. */
    val speed: Double?
        get() {
            if (moving.size < RoutingConfig.MIN_PACE_FIXES) return null
            val sorted = moving.map { it.second }.sorted()
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
        }

    companion object {
        /** Whether [measured] is so far from [planned] that the waits foreseen with it no longer hold. */
        fun differs(measured: Double, planned: Double) =
            kotlin.math.abs(measured - planned) / planned > RoutingConfig.PACE_CHANGE
    }
}
