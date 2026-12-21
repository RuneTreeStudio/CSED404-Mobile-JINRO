package com.mobilecomputing.manual_data_logger.routing

/**
 * A run as it is recorded, like a sports tracker does: the positions kept, in one segment per stretch between pauses,
 * and how far and how long the runner went. Every time is elapsed realtime.
 *
 * A position is kept only once it is [RoutingConfig.TRACK_MIN_STEP_M] from the last one, so that GPS drifting around a
 * runner waiting at a light adds no distance. One that would mean running faster than [RoutingConfig.MAX_SPEED] is a
 * jump of GPS, until it is confirmed by the next ones.
 *
 * For the pace, every position is also kept with its time and speed, waits included: see [trace].
 */
class TrackRecorder(startMs: Long) {
    private val stretches = mutableListOf(mutableListOf<GeoPoint>())
    private var lastKeptMs = 0L
    private var jumps = 0
    private var activeBeforeMs = 0L
    private var resumedAtMs: Long? = startMs
    private val samples = mutableListOf<TraceSample>()
    private val cuts = mutableListOf<Long>()
    private val startWaits = mutableListOf<LongRange>()
    private var waitingSinceMs: Long? = null // in active time

    /** In metres, without the gaps of the pauses. */
    var metres = 0.0
        private set

    val paused: Boolean get() = resumedAtMs == null

    /** Copies, one per stretch between pauses. */
    val segments: List<List<GeoPoint>> get() = stretches.filter { it.isNotEmpty() }.map { it.toList() }

    /** The whole run as one line, for saving it and following it again. */
    val line: List<GeoPoint> get() = stretches.flatten()

    /**
     * @param accuracy in metres
     * @param speed in metres per second, as GPS measured it; null if it did not say
     */
    fun onFix(atMs: Long, place: GeoPoint, accuracy: Double, speed: Double? = null) {
        if (paused || accuracy > RoutingConfig.MAX_ACCURACY_M) return
        // A fix taken just before the start or a resume still comes after the last one in time.
        val ms = activeMs(atMs).coerceAtLeast(samples.lastOrNull()?.ms ?: 0L)
        samples += TraceSample(ms, place, speed)
        val stretch = stretches.last()
        val last = stretch.lastOrNull()
        if (last != null) {
            val step = metresBetween(last, place)
            if (step < RoutingConfig.TRACK_MIN_STEP_M) return
            val seconds = (atMs - lastKeptMs) / 1000.0
            if (step > RoutingConfig.MAX_SPEED * seconds && jumps < RoutingConfig.TRACK_MAX_JUMPS) {
                jumps++
                return
            }
            metres += step
        }
        jumps = 0
        lastKeptMs = atMs
        stretch += place
    }

    fun pause(atMs: Long) {
        val since = resumedAtMs ?: return
        activeBeforeMs += atMs - since
        resumedAtMs = null
        setOffAt(activeBeforeMs)
    }

    /** The way from where the runner paused to where they are now is not counted. */
    fun resume(atMs: Long) {
        if (!paused) return
        resumedAtMs = atMs
        cuts += activeBeforeMs
        if (stretches.last().isNotEmpty()) stretches += mutableListOf<GeoPoint>()
    }

    /** The runner waits for the best moment to leave, until [setOff]. */
    fun waitToLeave(atMs: Long) {
        if (paused || waitingSinceMs != null) return
        waitingSinceMs = activeMs(atMs)
    }

    fun setOff(atMs: Long) = setOffAt(activeMs(atMs))

    private fun setOffAt(activeMs: Long) {
        val since = waitingSinceMs ?: return
        if (activeMs > since) startWaits += since..activeMs
        waitingSinceMs = null
    }

    /** The run in time, up to [atMs]: a wait to leave not over yet ends there. */
    fun trace(atMs: Long): RunTrace {
        val nowMs = activeMs(atMs)
        val waits = startWaits + listOfNotNull(waitingSinceMs?.takeIf { nowMs > it }?.let { it..nowMs })
        return RunTrace(samples.toList(), cuts.toList(), waits, nowMs, metres)
    }

    /** Time spent recording, pauses left out. */
    fun activeMs(nowMs: Long): Long = activeBeforeMs + (resumedAtMs?.let { nowMs - it } ?: 0L)

    fun state(finished: Boolean = false) = TrackState(segments, metres, activeBeforeMs, resumedAtMs, finished)
}

/**
 * What a recording shows, at the last position. Its time goes on between positions: see [activeMs].
 *
 * @property resumedAtMs null while paused, or once finished
 * @property finished stopped by the user, or with the session, and not saved yet
 */
data class TrackState(
    val segments: List<List<GeoPoint>> = emptyList(),
    val metres: Double = 0.0,
    val activeBeforeMs: Long = 0L,
    val resumedAtMs: Long? = null,
    val finished: Boolean = false
) {
    val paused: Boolean get() = resumedAtMs == null && !finished
    val recording: Boolean get() = resumedAtMs != null

    fun activeMs(nowMs: Long): Long = activeBeforeMs + (resumedAtMs?.let { nowMs - it } ?: 0L)
}
