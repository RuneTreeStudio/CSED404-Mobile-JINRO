package com.mobilecomputing.manual_data_logger.routing

/**
 * How long this runner takes to set off once the light turns green, from their stops at the lights of the route. Until
 * a few are known, the typical delay of people who walk, from part 2.
 *
 * The green is the one the cycle foresees, so a cycle a few seconds off makes a departure look early or late: the
 * median of the departures is kept, and the ones too far off are left out.
 */
class StartupMeter {
    private val delays = mutableListOf<Double>()
    private var stoppedSinceMs: Long? = null
    private var greenAtMs: Long? = null

    /**
     * @param speed in metres per second, null if GPS does not say
     * @param greenAtMs when the light the runner waits at should turn green, null if they are not at one, or it is not known
     */
    fun onFix(atMs: Long, speed: Double?, greenAtMs: Long?) {
        if (speed == null) return
        if (speed < RoutingConfig.MIN_MOVING_SPEED) {
            if (stoppedSinceMs == null) stoppedSinceMs = atMs
            if (this.greenAtMs == null) this.greenAtMs = greenAtMs
            return
        }
        val since = stoppedSinceMs
        val green = this.greenAtMs
        stoppedSinceMs = null
        this.greenAtMs = null
        if (since == null || green == null || atMs - since < RoutingConfig.MIN_STOP_MS || green < since) return
        val delay = (atMs - green) / 1000.0
        if (delay in 0.0..RoutingConfig.MAX_STARTUP_S) delays += delay
    }

    /** In seconds. */
    val seconds: Double
        get() {
            if (delays.size < RoutingConfig.MIN_STARTUPS) return RoutingConfig.STARTUP_S
            val sorted = delays.sorted()
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
        }
}
