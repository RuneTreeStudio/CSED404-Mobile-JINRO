package com.mobilecomputing.manual_data_logger.routing

/**
 * One position of a run, for its pace.
 *
 * @property ms since the start of the run, pauses left out
 * @property speed in metres per second, as GPS measured it; null if it did not say
 */
data class TraceSample(val ms: Long, val place: GeoPoint, val speed: Double?)

/**
 * A run in time, for its pace: every position GPS gave, not only those kept for its line. Times are in ms since the
 * start of the run, pauses left out.
 *
 * @property cuts where a pause was cut out of the time
 * @property startWaits when the runner waited for the best moment to leave, at the start or after a pause
 * @property durationMs pauses left out
 * @property metres as the run was measured while recorded
 */
data class RunTrace(
    val samples: List<TraceSample>,
    val cuts: List<Long> = emptyList(),
    val startWaits: List<LongRange> = emptyList(),
    val durationMs: Long = samples.lastOrNull()?.ms ?: 0L,
    val metres: Double = 0.0
) {
    /** The way run, for the map: a position at least [RoutingConfig.TRACK_MIN_STEP_M] from the last one kept. */
    fun line(): List<GeoPoint> {
        val line = mutableListOf<GeoPoint>()
        for (sample in samples) {
            val last = line.lastOrNull()
            if (last == null || metresBetween(last, sample.place) >= RoutingConfig.TRACK_MIN_STEP_M) line += sample.place
        }
        return line
    }
}
