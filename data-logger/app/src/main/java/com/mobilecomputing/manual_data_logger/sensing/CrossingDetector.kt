package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/** The user waited, then walked across. [startedMs] is when they set off. */
data class Crossed(
    val crossing: Crossing,
    val direction: CrossingDirection,
    val startedMs: Long,
    val waitMs: Long,
    val confidence: Double
)

/**
 * Detects a wait at a kerb followed by a walk to the opposite one.
 *
 * The finished track decides which crossing it was, which is far more reliable than the heading
 * while waiting. If two crossings still fit, nothing is reported.
 */
class CrossingDetector {
    private class Attempt(val start: Fix, val startedMs: Long, val waitMs: Long, val options: List<Crossing>)

    private var waitingAt: Fix? = null
    private var waitingSinceMs = 0L
    private var attempt: Attempt? = null

    fun update(
        nowMs: Long,
        fix: Fix,
        motion: Motion,
        motionSinceMs: Long,
        signalled: List<Crossing>
    ): Crossed? {
        if (motion == Motion.WAITING) {
            val current = attempt
            // GPS lags, so the last metres of a track can arrive after the user has stopped.
            val finished = current?.let { finish(it, fix) }
            attempt = null
            waitingAt = fix
            waitingSinceMs = motionSinceMs
            return finished
        }
        if (!motion.isMoving) return null

        waitingAt?.let { start ->
            waitingAt = null
            attempt = begin(start, motionSinceMs, motionSinceMs - waitingSinceMs, signalled)
        }

        val current = attempt ?: return null
        val longest = current.options.maxOf { offsetMetres(it.latA, it.lonA, it.latB, it.lonB).length }
        val deadline = current.startedMs + SensingConfig.CROSSING_GRACE_MS +
            (longest / SensingConfig.MIN_CROSSING_SPEED * 1000).toLong()
        if (nowMs > deadline || (fix.speed ?: 0f) > SensingConfig.MAX_PEDESTRIAN_SPEED) {
            attempt = null
            return null
        }
        return finish(current, fix)?.also { attempt = null }
    }

    private fun begin(start: Fix, startedMs: Long, waitMs: Long, signalled: List<Crossing>): Attempt? {
        if (waitMs < SensingConfig.MIN_WAIT_MS || start.accuracy > SensingConfig.MAX_FIX_ERROR_M) return null
        // Waiting farther off means setting off says nothing about the light, e.g. at a bus stop.
        val options = signalled.filter { crossing ->
            crossing.directedFrom(start.latitude, start.longitude)
                .any { it.near.length <= SensingConfig.WAIT_RADIUS_M }
        }
        return if (options.isEmpty()) null else Attempt(start, startedMs, waitMs, options)
    }

    private fun finish(attempt: Attempt, fix: Fix): Crossed? {
        if (fix.accuracy > SensingConfig.MAX_FIX_ERROR_M) return null
        val start = attempt.start
        val track = offsetMetres(start.latitude, start.longitude, fix.latitude, fix.longitude)

        val fits = attempt.options
            .flatMap { it.directedFrom(start.latitude, start.longitude) }
            .filter { it.near.length <= SensingConfig.WAIT_RADIUS_M }
            .mapNotNull { directed ->
                val axis = directed.axis
                val progress = ((track - directed.near) dot axis) / (axis dot axis)
                val error = angleBetween(track.bearing, axis.bearing)
                val aside = abs((track - directed.near).let { it.x * axis.y - it.y * axis.x }) / axis.length
                if (progress < SensingConfig.CROSSED_FRACTION ||
                    error > SensingConfig.MAX_TRACK_ERROR_DEG ||
                    aside > max(SensingConfig.WAIT_RADIUS_M / 2, fix.accuracy.toDouble())
                ) {
                    null
                } else {
                    directed to exp(-(error / 25).let { it * it } - (aside / 8).let { it * it })
                }
            }
            .sortedByDescending { it.second }

        val (best, fit) = fits.firstOrNull() ?: return null
        val confidence = fit / fits.sumOf { it.second }
        if (confidence < SensingConfig.MATCH_MIN_CONFIDENCE) return null
        return Crossed(best.crossing, best.direction, attempt.startedMs, attempt.waitMs, fit * confidence)
    }
}
