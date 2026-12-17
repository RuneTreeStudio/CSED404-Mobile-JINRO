package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.angleBetween
import com.mobilecomputing.manual_data_logger.geo.axis
import com.mobilecomputing.manual_data_logger.geo.directedFrom
import com.mobilecomputing.manual_data_logger.geo.offsetMetres
import kotlin.math.exp
import kotlin.math.max

/**
 * Finds the crossings that GPS cannot follow: between tall buildings it can be 20 m off, on the wrong
 * side of the street, and miss the first steps.
 *
 * Here GPS only tells which crossings are near. The user must have waited, then taken enough steps in
 * the direction of one of them. The set-off is known to the second; the direction may only be known
 * later, once [compass] has learned how the phone lies in the pocket.
 */
class SetOffDetector(private val compass: WalkCompass) {
    private class SetOff(val from: Fix, val startedMs: Long, val waitMs: Long) {
        var stoppedMs: Long? = null
        var isDecided = false
        val followed = mutableListOf<Fix>() // the first seconds
    }

    private val waited = ArrayDeque<Fix>()
    private var waitingSinceMs: Long? = null
    private val setOffs = mutableListOf<SetOff>()

    /** Magnetic declination at the user's position, degrees east of true north. */
    var declination = 0f

    /** Reports at most one crossing at a time. */
    fun update(nowMs: Long, fix: Fix, motion: Motion, motionSinceMs: Long, signalled: List<Crossing>): Crossed? {
        follow(fix, motion, motionSinceMs)
        return decide(nowMs, signalled) { setOff ->
            val agoMs = nowMs - setOff.startedMs
            val isOver = setOff.stoppedMs != null || agoMs >= SensingConfig.SET_OFF_WALK_MS
            isOver && (compass.isSure(setOff.startedMs, setOff.startedMs + SensingConfig.SET_OFF_DIRECTION_MS) ||
                agoMs >= SensingConfig.SET_OFF_DECIDED_MS)
        }
    }

    /** Decides about everything still open with what is known now. Call it until it returns null. */
    fun settle(nowMs: Long, signalled: List<Crossing>): Crossed? = decide(nowMs, signalled) { true }

    /** Another detector reported this walk. */
    fun forget(crossed: Crossed) {
        setOffs.removeAll { it.mayBe(crossed) }
    }

    /** Whether GPS lost the user when they set off on this walk. */
    fun outranGps(crossed: Crossed) = setOffs.any { it.mayBe(crossed) && movedOnGps(it) == null }

    /**
     * GPS can notice a crossing late, when the wait before it seems to have nothing to do with it. Returns
     * it with the wait and the time the user really set off, if they waited there and went straight across.
     */
    fun timed(crossed: Crossed): Crossed {
        if (crossed.waitMs > 0) return crossed
        val setOff = setOffs.lastOrNull { it.mayBe(crossed) && movedOnGps(it) == null } ?: return crossed
        val kerb = crossed.crossing.directedFrom(setOff.from.latitude, setOff.from.longitude)
            .first { it.direction == crossed.direction }.near
        if (kerb.length > WAITED_WITHIN_M) return crossed
        val axis = crossed.crossing.axis(crossed.direction)
        val walked = compass.direction(
            setOff.startedMs + 1_000, setOff.startedMs + SensingConfig.SET_OFF_DIRECTION_MS, declination
        ) ?: return crossed
        if (angleBetween(walked.degrees, axis.bearing) > SensingConfig.SET_OFF_TURN_DEG) return crossed
        return crossed.copy(
            startedMs = setOff.startedMs, endedMs = setOff.startedMs + timeToCross(axis.length), waitMs = setOff.waitMs
        )
    }

    /** The time it takes at least, in milliseconds. */
    private fun timeToCross(metres: Double) =
        max(SensingConfig.SET_OFF_MIN_WALK_MS, (metres / SensingConfig.FAST_PACE * 1000).toLong())

    /** Whether [crossed] may be this walk, as GPS saw it. */
    private fun SetOff.mayBe(crossed: Crossed) =
        startedMs <= crossed.endedMs && crossed.startedMs <= startedMs + GPS_LATE_MS

    private fun follow(fix: Fix, motion: Motion, motionSinceMs: Long) {
        setOffs.removeAll { it.isDecided && fix.elapsedMs - it.startedMs > KEPT_MS }
        for (setOff in setOffs) {
            val isNew = fix.elapsedMs > (setOff.followed.lastOrNull()?.elapsedMs ?: setOff.startedMs)
            if (isNew && setOff.stoppedMs == null && fix.elapsedMs <= setOff.startedMs + SensingConfig.GPS_FOLLOWED_MS) {
                setOff.followed += fix
            }
        }
        if (motion == Motion.WAITING) {
            if (waitingSinceMs == null) {
                waitingSinceMs = motionSinceMs
                setOffs.lastOrNull()?.let { if (it.stoppedMs == null) it.stoppedMs = motionSinceMs }
            }
            if (fix.elapsedMs > (waited.lastOrNull()?.elapsedMs ?: 0)) waited.addLast(fix)
            while (fix.elapsedMs - waited.first().elapsedMs > WAIT_KEPT_MS) waited.removeFirst()
        } else if (motion.isMoving) {
            val since = waitingSinceMs ?: return
            waitingSinceMs = null
            // Indoors GPS is lost, and the last position says nothing about where this walk began.
            val before = waited.filter { it.elapsedMs in motionSinceMs - WAIT_KEPT_MS..motionSinceMs }
            waited.clear()
            val waitMs = motionSinceMs - since
            if (waitMs >= SensingConfig.MIN_WAIT_MS && before.isNotEmpty()) {
                setOffs += SetOff(average(before), motionSinceMs, waitMs)
            }
        }
    }

    private fun decide(nowMs: Long, signalled: List<Crossing>, isReady: (SetOff) -> Boolean): Crossed? {
        for (setOff in setOffs.filter { !it.isDecided && isReady(it) }) {
            setOff.isDecided = true
            crossingWalked(setOff, nowMs, signalled)?.let {
                setOffs -= setOff
                return it
            }
        }
        return null
    }

    private fun crossingWalked(setOff: SetOff, nowMs: Long, signalled: List<Crossing>): Crossed? {
        val walkedMs = (setOff.stoppedMs ?: nowMs) - setOff.startedMs
        // Not from the very first step, when they are still turning.
        val first = setOff.startedMs + 1_000..setOff.startedMs + minOf(walkedMs, SensingConfig.SET_OFF_DIRECTION_MS)
        // Nobody waits for a light with their back to the road.
        val waiting = setOff.startedMs - 8_000..setOff.startedMs - 1_000
        if ((compass.turned(waiting, first) ?: 0.0) > SensingConfig.TURNED_BACK_DEG) return null
        val direction = compass.direction(first.first, first.last, declination) ?: return null
        // A short stop is seldom for a light, so everything else has to fit better.
        val doubt = 1 + SensingConfig.SHORT_WAIT_DOUBT * exp(-setOff.waitMs / SensingConfig.SHORT_WAIT_MS)
        val moved = movedOnGps(setOff)
        // With the error GPS really has, rather than the one it claims.
        val from = setOff.from.copy(
            accuracy = if (moved == null) SensingConfig.POOR_FIX_ERROR_M else SensingConfig.GOOD_FIX_ERROR_M
        )
        val match = CrossingMatcher.match(from, direction, signalled, SensingConfig.NO_MATCH_WEIGHT * doubt)
            as? Match.Matched ?: return null
        val crossing = match.candidate.crossing
        val axis = crossing.axis(match.candidate.direction)
        if (moved != null && angleBetween(moved.bearing, axis.bearing) > SensingConfig.SET_OFF_TURN_DEG) return null
        val neededMs = timeToCross(axis.length)
        if (walkedMs < neededMs) return null
        // Across a road they go straight to the other side. Someone looking at shops soon turns.
        val last = setOff.startedMs + neededMs / 2..setOff.startedMs + neededMs
        if ((compass.turned(first, last) ?: 0.0) > SensingConfig.SET_OFF_TURN_DEG) return null
        return Crossed(
            crossing, match.candidate.direction, setOff.startedMs, setOff.startedMs + neededMs, setOff.waitMs,
            match.candidate.confidence
        )
    }

    /** Where GPS saw the user go, or null if it did not keep up with their steps. Then it knows nothing. */
    private fun movedOnGps(setOff: SetOff): Vec? {
        val noticed = setOff.followed.find { (it.speed ?: 0f) >= SensingConfig.MOVING_SPEED } ?: return null
        if (noticed.elapsedMs - setOff.startedMs > SensingConfig.GPS_NOTICES_MS) return null
        val seen = average(setOff.followed.takeLast(3))
        val moved = offsetMetres(setOff.from.latitude, setOff.from.longitude, seen.latitude, seen.longitude)
        val walked = SensingConfig.WALKING_PACE * (seen.elapsedMs - setOff.startedMs) / 1000
        return moved.takeIf { walked - it.length <= SensingConfig.GPS_BEHIND_M }
    }

    private fun average(fixes: List<Fix>) = Fix(
        elapsedMs = fixes.sumOf { it.elapsedMs } / fixes.size,
        latitude = fixes.sumOf { it.latitude } / fixes.size,
        longitude = fixes.sumOf { it.longitude } / fixes.size,
        accuracy = fixes.maxOf { it.accuracy }
    )

    private companion object {
        const val WAIT_KEPT_MS = 15_000L
        const val GPS_LATE_MS = 30_000L
        const val KEPT_MS = 60_000L // if no crossing was found, in case GPS finds it later
        const val WAITED_WITHIN_M = 20.0
    }
}
