package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.angleBetween
import com.mobilecomputing.manual_data_logger.geo.directedFrom
import com.mobilecomputing.manual_data_logger.geo.axis
import com.mobilecomputing.manual_data_logger.geo.distanceFrom
import com.mobilecomputing.manual_data_logger.geo.offsetMetres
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
    private val compass = WalkCompass()
    private val setOffs = SetOffDetector(compass)
    private val reported = ArrayDeque<Crossed>()
    private val vehicle = VehicleGuard()
    private val held = mutableListOf<Crossed>() // until the ride after them shows who made them

    private var signalled = emptyList<Crossing>()
    private var unsignalled = emptyList<Crossing>()
    private var pin: Pin? = null
    private var walked: Candidate? = null // the crossing last matched, kept while the user walks across it
    private var lastFix: Fix? = null
    private var inferredGreens = 0
    private var lastInferred: Inferred? = null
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
        headings.screenOn = on
        compass.onMoved(lastMs, inHand = on)
    }

    fun setDeclination(degrees: Float) {
        headings.declination = degrees
        setOffs.declination = degrees
    }

    fun onAccelerometer(elapsedMs: Long, magnitude: Float) = motion.onAccelerometer(elapsedMs, magnitude)

    fun onCompass(elapsedMs: Long, magneticDegrees: Float, tiltDegrees: Float) =
        headings.onCompass(elapsedMs, magneticDegrees, tiltDegrees)

    /** How the phone is turned, in any position, unlike the compass. See [WalkCompass.onYaw]. */
    fun onYaw(elapsedMs: Long, compass: Float, gyro: Float? = null, heldToRead: Boolean = true) =
        this.compass.onYaw(elapsedMs, compass, gyro, heldToRead)

    /** The session is over: decides about the last walks with what is known. */
    fun finish() {
        settle()
        release(Long.MAX_VALUE)
    }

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
        vehicle.onFix(fix, motion.shaking)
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

        val match = pinnedMatch(fix) ?: walkedMatch(fix) ?: CrossingMatcher.match(fix, heading, signalled)
        walked = (match as? Match.Matched)?.candidate ?: walked?.takeIf { isOn(it, fix) }
        val riding = vehicle.inVehicle(fix.elapsedMs)
        val modeOnFoot = modes.update(
            nowMs, fix, heading, currentMotion, motion.sinceMs,
            atCrossing = tier == Tier.AT_CROSSING,
            match = match,
            signalled = signalled
        ) { CrossingMatcher.match(fix, heading, unsignalled) }
        // A vehicle at a stop is not someone at a crossing.
        val mode = if (riding) Mode.Idle else modeOnFoot

        detector.update(nowMs, fix, currentMotion, motion.sinceMs, signalled)?.takeIf(::isPlausible)?.let {
            val timed = setOffs.timed(it)
            setOffs.forget(it)
            report(timed)
        }
        compass.learn(nowMs, currentMotion, motion.sinceMs)
        setOffs.update(nowMs, fix, currentMotion, motion.sinceMs, signalled)?.let(::report)

        release(nowMs)
        state = SensingState(
            true, fix, heading, currentMotion, tier, mode, nearest, inferredGreens, riding,
            motionSinceMs = motion.sinceMs,
            onCrossing = currentMotion.isMoving && !riding && walked?.let { isOn(it, fix) } == true,
            lastInferred = lastInferred
        )
        return state
    }

    /** GPS can drift across a road by itself, so the way the user walked has to agree. */
    private fun isPlausible(crossed: Crossed): Boolean {
        // In the hand the phone may point aside, so there GPS is believed as long as it keeps up.
        if (headings.screenOn && !setOffs.outranGps(crossed)) return true
        val waiting = crossed.startedMs - 8_000..crossed.startedMs - 1_000
        val setOff = crossed.startedMs + 1_000..crossed.startedMs + SensingConfig.SET_OFF_DIRECTION_MS
        if (crossed.waitMs > 0 && (compass.turned(waiting, setOff) ?: 0.0) > SensingConfig.TURNED_BACK_DEG) return false
        val walked = compass.direction(crossed.startedMs, crossed.endedMs, headings.declination) ?: return true
        val axis = crossed.crossing.axis(crossed.direction)
        return angleBetween(walked.degrees, axis.bearing) <= SensingConfig.VETO_DEG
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
        held += crossed
    }

    /** Passes on the walks held long enough to tell, unless they were rides. */
    private fun release(nowMs: Long) {
        val ready = held.filter { nowMs == Long.MAX_VALUE || vehicle.canJudge(it, nowMs) }
        held -= ready.toSet()
        for (crossed in ready) {
            if (vehicle.byVehicle(crossed)) continue
            inferredGreens++
            if (nowMs != Long.MAX_VALUE) lastInferred = Inferred(crossed, nowMs)
            onCrossed(crossed)
        }
    }

    /**
     * The crossing the user is walking across. The matcher only knows a crossing from its kerb, so halfway across a
     * wide road it loses it, and the session would look ahead to the next one while the user is still on this one.
     */
    private fun walkedMatch(fix: Fix): Match? {
        val candidate = walked?.takeIf { isOn(it, fix) } ?: return null
        return Match.Matched(candidate)
    }

    /** Past the first steps from the near kerb, and not yet past the far one. */
    private fun isOn(candidate: Candidate, fix: Fix): Boolean {
        if (signalled.none { it.id == candidate.crossing.id }) return false
        val axis = candidate.crossing.axis(candidate.direction)
        val nearKerb = candidate.crossing.directedFrom(fix.latitude, fix.longitude)
            .first { it.direction == candidate.direction }.near
        val fromKerb = Vec(-nearKerb.x, -nearKerb.y)
        val length = axis.length
        if (length == 0.0) return false
        val along = (fromKerb dot axis) / length
        val aside = abs(fromKerb.x * axis.y - fromKerb.y * axis.x) / length
        return along in SensingConfig.ON_CROSSING_FROM_M..length + SensingConfig.ON_CROSSING_FROM_M &&
            aside <= maxOf(SensingConfig.ON_CROSSING_ASIDE_M, fix.accuracy.toDouble())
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
