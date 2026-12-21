package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.geo.angleBetween
import com.mobilecomputing.manual_data_logger.geo.directedFrom

/** Switches between observing the crossing the user is at and looking ahead to the next one. */
class ModeController {
    private var smoothedSpeed: Double? = null

    fun onFix(fix: Fix) {
        val speed = fix.speed?.toDouble() ?: return
        if (speed < SensingConfig.STILL_SPEED) return // a stop must not drag the pace down
        smoothedSpeed = smoothedSpeed
            ?.let { it + SensingConfig.SPEED_SMOOTHING * (speed - it) }
            ?: speed
    }

    /**
     * @param match result among crossings with a signal
     * @param matchWithoutSignal looks for a crossing the map shows without one; only called if needed
     */
    fun update(
        nowMs: Long,
        fix: Fix,
        heading: Heading?,
        motion: Motion,
        motionSinceMs: Long,
        atCrossing: Boolean,
        match: Match,
        signalled: List<Crossing>,
        matchWithoutSignal: () -> Match
    ): Mode {
        if (atCrossing && (match != Match.None || motion == Motion.WAITING)) {
            return Mode.Detecting(match)
        }
        if (motion == Motion.WAITING && nowMs - motionSinceMs >= SensingConfig.UNMAPPED_AFTER_MS) {
            // Asking about a light there only makes sense if the user is likely to be at that crossing.
            return Mode.Unmapped(matchWithoutSignal().sure)
        }
        if (motion.isMoving && heading?.source == HeadingSource.COURSE) {
            return predict(fix, heading, signalled) ?: Mode.Idle
        }
        return Mode.Idle
    }

    /**
     * The nearest crossing ahead, whichever way it runs: at a junction the user may turn to cross the road beside
     * them. When only crossings along the walk were taken, the map fell back to the nearest crossing for half of a
     * real walk, often one behind the user.
     */
    private fun predict(fix: Fix, heading: Heading, signalled: List<Crossing>): Mode.Predicting? {
        val speed = smoothedSpeed ?: return null
        return signalled.asSequence()
            .flatMap { it.directedFrom(fix.latitude, fix.longitude) }
            .filter {
                it.near.length <= SensingConfig.PREDICTION_RANGE_M &&
                    angleBetween(it.near.bearing, heading.degrees) <= SensingConfig.PREDICTION_CONE_DEG
            }
            .minByOrNull { it.near.length }
            ?.let {
                Mode.Predicting(it.crossing, it.direction, it.near.length, it.near.length / speed)
            }
    }
}
