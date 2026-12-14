package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import kotlin.math.exp
import kotlin.math.max

/**
 * Finds the crossings that GPS cannot follow: in a pocket, between tall buildings, it can be 20 m off,
 * on the wrong side of the street, and miss the first steps.
 *
 * Here GPS only tells which crossings are near. The user must have waited, then taken enough steps in
 * the direction of one of them. The set-off is known to the second; the direction may only be known
 * later, once [compass] has learned how the phone lies in the pocket.
 */
class SetOffDetector(private val compass: PocketCompass) {
    private class SetOff(val from: Fix, val startedMs: Long, val waitMs: Long) {
        var stoppedMs: Long? = null
    }

    private val waited = ArrayDeque<Fix>()
    private var waitingSinceMs: Long? = null
    private val pending = mutableListOf<SetOff>()

    /** Only call it while the phone is in a pocket. Reports at most one crossing at a time. */
    fun update(nowMs: Long, fix: Fix, motion: Motion, motionSinceMs: Long, signalled: List<Crossing>): Crossed? {
        follow(fix, motion, motionSinceMs)
        return decide(nowMs, signalled) { setOff ->
            val agoMs = nowMs - setOff.startedMs
            val isOver = setOff.stoppedMs != null || agoMs >= SensingConfig.SET_OFF_WALK_MS
            isOver && (compass.learned >= SensingConfig.ANGLES_ENOUGH || agoMs >= SensingConfig.SET_OFF_DECIDED_MS)
        }
    }

    /** Decides about everything still open with what is known now. Call it until it returns null. */
    fun settle(nowMs: Long, signalled: List<Crossing>): Crossed? = decide(nowMs, signalled) { true }

    /** Starts afresh: the phone was taken out, or put away. */
    fun reset() {
        pending.clear()
        waited.clear()
        waitingSinceMs = null
    }

    /** Another detector reported this walk. */
    fun forget(crossed: Crossed) {
        pending.removeAll { it.startedMs <= crossed.endedMs && (it.stoppedMs ?: Long.MAX_VALUE) >= crossed.startedMs }
    }

    private fun follow(fix: Fix, motion: Motion, motionSinceMs: Long) {
        if (motion == Motion.WAITING) {
            if (waitingSinceMs == null) {
                waitingSinceMs = motionSinceMs
                pending.lastOrNull()?.let { if (it.stoppedMs == null) it.stoppedMs = motionSinceMs }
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
                pending += SetOff(average(before), motionSinceMs, waitMs)
            }
        }
    }

    private fun decide(nowMs: Long, signalled: List<Crossing>, isReady: (SetOff) -> Boolean): Crossed? {
        for (setOff in pending.filter(isReady)) {
            pending -= setOff
            crossingWalked(setOff, nowMs, signalled)?.let { return it }
        }
        return null
    }

    private fun crossingWalked(setOff: SetOff, nowMs: Long, signalled: List<Crossing>): Crossed? {
        if (compass.turnedBack(setOff.startedMs)) return null
        val walkedMs = (setOff.stoppedMs ?: nowMs) - setOff.startedMs
        fun direction(fromMs: Long, toMs: Long) =
            compass.direction(setOff.startedMs + fromMs, setOff.startedMs + toMs)

        // Not from the very first step, when they are still turning.
        val direction = direction(1_000, minOf(walkedMs, SensingConfig.SET_OFF_DIRECTION_MS)) ?: return null
        // A short stop is seldom for a light, so everything else has to fit better.
        val doubt = 1 + SensingConfig.SHORT_WAIT_DOUBT * exp(-setOff.waitMs / SensingConfig.SHORT_WAIT_MS)
        val match = CrossingMatcher.match(setOff.from, direction, signalled, SensingConfig.NO_MATCH_WEIGHT * doubt)
            as? Match.Matched ?: return null
        val crossing = match.candidate.crossing
        val length = offsetMetres(crossing.latA, crossing.lonA, crossing.latB, crossing.lonB).length
        val neededMs = max(
            SensingConfig.SET_OFF_MIN_WALK_MS,
            (length / SensingConfig.FAST_PACE * 1000).toLong()
        )
        if (walkedMs < neededMs) return null
        // Across a road they go straight to the other side. Someone looking at shops soon turns.
        val later = direction(neededMs / 2, neededMs) ?: return null
        if (angleBetween(later.degrees, direction.degrees) > SensingConfig.SET_OFF_TURN_DEG) return null
        return Crossed(
            crossing, match.candidate.direction, setOff.startedMs, setOff.startedMs + neededMs, setOff.waitMs,
            match.candidate.confidence
        )
    }

    /** Where the user waited, with the error GPS really has rather than the one it claims. */
    private fun average(fixes: List<Fix>) = Fix(
        elapsedMs = fixes.last().elapsedMs,
        latitude = fixes.sumOf { it.latitude } / fixes.size,
        longitude = fixes.sumOf { it.longitude } / fixes.size,
        accuracy = SensingConfig.POCKET_FIX_ERROR_M
    )

    private companion object {
        const val WAIT_KEPT_MS = 15_000L
    }
}
