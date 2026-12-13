package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection

/**
 * Turns raw samples into a [SensingState]. Has no Android dependencies, so recorded or simulated
 * walks can be replayed through it in unit tests. Not thread-safe: call it from one thread.
 */
class SensingEngine(private val onCrossed: (Crossed) -> Unit) {
    private class Pin(val crossingId: String, val direction: CrossingDirection, val at: Fix)

    private val motion = MotionClassifier()
    private val headings = HeadingSelector()
    private val polling = PollingPolicy()
    private val modes = ModeController()
    private val detector = CrossingDetector()

    private var signalled = emptyList<Crossing>()
    private var unsignalled = emptyList<Crossing>()
    private var pin: Pin? = null
    private var lastFix: Fix? = null
    private var inferredGreens = 0

    var state = SensingState(running = true)
        private set

    fun setCrossings(crossings: List<Crossing>) {
        val (with, without) = crossings.partition { it.hasSignal }
        signalled = with
        unsignalled = without
        lastFix?.let { refresh(it.elapsedMs) }
    }

    fun setScreenOn(on: Boolean) {
        headings.screenOn = on
    }

    fun setDeclination(degrees: Float) {
        headings.declination = degrees
    }

    fun onAccelerometer(elapsedMs: Long, magnitude: Float) = motion.onAccelerometer(elapsedMs, magnitude)

    fun onCompass(elapsedMs: Long, magneticDegrees: Float, tiltDegrees: Float) =
        headings.onCompass(elapsedMs, magneticDegrees, tiltDegrees)

    /** The user said which crossing they are at. Holds until they walk away from this spot. */
    fun pin(candidate: Candidate) {
        val fix = lastFix ?: return
        pin = Pin(candidate.crossing.id, candidate.direction, fix)
        refresh(fix.elapsedMs)
    }

    fun onFix(raw: Fix, nowMs: Long = raw.elapsedMs): SensingState {
        val fix = withDerivedMotion(raw)
        lastFix = fix
        motion.onFix(fix)
        headings.onFix(fix)
        modes.onFix(fix)
        return refresh(nowMs)
    }

    /** Call about once a second between fixes, so motion changes are not tied to the GPS rate. */
    fun refresh(nowMs: Long): SensingState {
        val fix = lastFix ?: return state
        val currentMotion = motion.update(nowMs)
        val heading = headings.select(nowMs, fix, currentMotion)
        val nearest = signalled
            .map { Nearest(it, it.distanceFrom(fix.latitude, fix.longitude)) }
            .minByOrNull { it.distanceMetres }
        val tier = polling.update(fix, nearest?.distanceMetres, currentMotion, motion.sinceMs)

        val match = pinnedMatch(fix) ?: CrossingMatcher.match(fix, heading, signalled)
        val mode = modes.update(
            nowMs, fix, heading, currentMotion, motion.sinceMs,
            atCrossing = tier == Tier.AT_CROSSING,
            match = match,
            signalled = signalled
        ) { CrossingMatcher.match(fix, heading, unsignalled) }

        detector.update(nowMs, fix, currentMotion, motion.sinceMs, signalled)?.let {
            inferredGreens++
            onCrossed(it)
        }

        state = SensingState(true, fix, heading, currentMotion, tier, mode, nearest, inferredGreens)
        return state
    }

    private fun pinnedMatch(fix: Fix): Match? {
        val current = pin ?: return null
        val crossing = signalled.find { it.id == current.crossingId }
        val moved = offsetMetres(current.at.latitude, current.at.longitude, fix.latitude, fix.longitude)
        if (moved.length > SensingConfig.WAIT_RADIUS_M + fix.accuracy) {
            pin = null
            return null
        }
        return crossing?.let { Match.Matched(Candidate(it, current.direction, 1.0)) }
    }

    /** Some providers omit speed and course; estimate them from the previous fix. */
    private fun withDerivedMotion(fix: Fix): Fix {
        if (fix.speed != null) return fix
        val previous = lastFix ?: return fix
        val seconds = (fix.elapsedMs - previous.elapsedMs) / 1000.0
        if (seconds <= 0 || seconds > 15) return fix
        val step = offsetMetres(previous.latitude, previous.longitude, fix.latitude, fix.longitude)
        return fix.copy(
            speed = (step.length / seconds).toFloat(),
            course = fix.course ?: step.bearing.toFloat()
        )
    }
}
