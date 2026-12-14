package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import kotlin.math.abs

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
    private val compass = PocketCompass()
    private val setOffs = SetOffDetector(compass)
    private val reported = ArrayDeque<Crossed>()

    private var signalled = emptyList<Crossing>()
    private var unsignalled = emptyList<Crossing>()
    private var pin: Pin? = null
    private var lastFix: Fix? = null
    private var inferredGreens = 0
    private var lastMs = 0L

    var state = SensingState(running = true)
        private set

    fun setCrossings(crossings: List<Crossing>) {
        val (with, without) = crossings.partition { it.hasSignal }
        signalled = with
        unsignalled = without
        lastFix?.let { refresh(it.elapsedMs) }
    }

    /** With the screen off, the phone is taken to be in a pocket. */
    fun setScreenOn(on: Boolean) {
        if (on == headings.screenOn) return
        if (on) settle() // while the angle it had in the pocket is still known
        compass.reset()
        setOffs.reset()
        headings.screenOn = on
    }

    fun setDeclination(degrees: Float) {
        headings.declination = degrees
    }

    fun onAccelerometer(elapsedMs: Long, magnitude: Float) = motion.onAccelerometer(elapsedMs, magnitude)

    fun onCompass(elapsedMs: Long, magneticDegrees: Float, tiltDegrees: Float) =
        headings.onCompass(elapsedMs, magneticDegrees, tiltDegrees)

    /** The direction of an axis of the phone that means something in any position, unlike the compass. */
    fun onYaw(elapsedMs: Long, degrees: Float) = compass.onYaw(elapsedMs, degrees)

    /** The session is over: decides about the last walks with what is known. */
    fun finish() = settle()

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
        compass.onFix(fix)
        modes.onFix(fix)
        return refresh(nowMs)
    }

    /** Call about once a second between fixes, so motion changes are not tied to the GPS rate. */
    fun refresh(nowMs: Long): SensingState {
        val fix = lastFix ?: return state
        lastMs = nowMs
        val currentMotion = motion.update(nowMs)
        val heading = headings.select(nowMs, fix, currentMotion)
        val nearest = signalled
            .map { Nearest(it, it.distanceFrom(fix.latitude, fix.longitude)) }
            .minByOrNull { it.distanceMetres }
        val tier = polling.update(nowMs, fix, nearest?.distanceMetres, currentMotion, motion.sinceMs)

        val match = pinnedMatch(fix) ?: CrossingMatcher.match(fix, heading, signalled)
        val mode = modes.update(
            nowMs, fix, heading, currentMotion, motion.sinceMs,
            atCrossing = tier == Tier.AT_CROSSING,
            match = match,
            signalled = signalled
        ) { CrossingMatcher.match(fix, heading, unsignalled) }

        detector.update(nowMs, fix, currentMotion, motion.sinceMs, signalled)?.takeIf(::isPlausible)?.let {
            setOffs.forget(it)
            report(it)
        }
        if (!headings.screenOn) {
            compass.learn(nowMs, currentMotion, motion.sinceMs)
            setOffs.update(nowMs, fix, currentMotion, motion.sinceMs, signalled)?.let(::report)
        }

        state = SensingState(true, fix, heading, currentMotion, tier, mode, nearest, inferredGreens)
        return state
    }

    /** In a pocket, GPS can drift across a road by itself, so the way the user walked has to agree. */
    private fun isPlausible(crossed: Crossed): Boolean {
        if (headings.screenOn) return true
        if (crossed.waitMs > 0 && compass.turnedBack(crossed.startedMs)) return false
        val walked = compass.direction(crossed.startedMs, crossed.endedMs) ?: return true
        val axis = offsetMetres(
            crossed.crossing.latA, crossed.crossing.lonA, crossed.crossing.latB, crossed.crossing.lonB
        ).bearing
        val expected = if (crossed.direction == CrossingDirection.A_TO_B) axis else axis + 180
        return angleBetween(walked.degrees, expected) <= SensingConfig.POCKET_VETO_DEG
    }

    private fun settle() {
        while (true) report(setOffs.settle(lastMs, signalled) ?: return)
    }

    /** Both detectors can find the same walk, and GPS may see it late or the wrong way round. */
    private fun report(crossed: Crossed) {
        val known = reported.any {
            val apartMs = abs(crossed.startedMs - it.startedMs)
            if (crossed.crossing.id != it.crossing.id) {
                crossed.startedMs < it.endedMs && it.startedMs < crossed.endedMs
            } else {
                apartMs < SensingConfig.SAME_WALK_MS ||
                    crossed.direction == it.direction && apartMs < SensingConfig.RECROSS_MS
            }
        }
        if (known) return
        reported.addLast(crossed)
        if (reported.size > 10) reported.removeFirst()
        inferredGreens++
        onCrossed(crossed)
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
