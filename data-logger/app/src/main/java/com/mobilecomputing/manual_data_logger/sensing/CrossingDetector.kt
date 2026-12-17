package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.geo.DirectedCrossing
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.angleBetween
import com.mobilecomputing.manual_data_logger.geo.directedFrom
import com.mobilecomputing.manual_data_logger.geo.offsetMetres
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * The user walked across, from [startedMs] to [endedMs] at least. [waitMs] is how long they waited
 * at the kerb before setting off, or 0 if they did not.
 */
data class Crossed(
    val crossing: Crossing,
    val direction: CrossingDirection,
    val startedMs: Long,
    val endedMs: Long,
    val waitMs: Long,
    val confidence: Double
)

/**
 * Follows the user on GPS from one kerb to the opposite one, and measures the wait before if there was
 * one. [SetOffDetector] takes over where GPS is too poor for that.
 *
 * The finished track decides which crossing it was, which is far more reliable than the heading
 * while waiting. If two crossings still fit, nothing is reported.
 */
class CrossingDetector {
    private class Attempt(val start: Fix, val startedMs: Long, val waitMs: Long, val options: List<Crossing>) {
        /** The crossings whose near kerb the user waited at, seen from where they waited. */
        val directed
            get() = options
                .flatMap { it.directedFrom(start.latitude, start.longitude) }
                .filter { it.near.length <= SensingConfig.WAIT_RADIUS_M }
    }

    private class Step(val fix: Fix, val waiting: Boolean)

    private class Fit(val crossed: Crossed, val score: Double)

    private var waitingAt: Fix? = null
    private var waitingSinceMs = 0L
    private var attempt: Attempt? = null
    private val track = ArrayDeque<Step>()

    fun update(
        nowMs: Long,
        fix: Fix,
        motion: Motion,
        motionSinceMs: Long,
        signalled: List<Crossing>
    ): Crossed? {
        val isNewFix = fix.elapsedMs > (track.lastOrNull()?.fix?.elapsedMs ?: Long.MIN_VALUE)
        if (isNewFix) {
            track.addLast(Step(fix, motion == Motion.WAITING))
            while (fix.elapsedMs - track.first().fix.elapsedMs > SensingConfig.TRACK_KEPT_MS) track.removeFirst()
        }
        val crossed = afterWaiting(nowMs, fix, motion, motionSinceMs, signalled)
            ?: if (isNewFix) alongTrack(signalled) else null
        if (crossed != null) {
            attempt = null
            track.clear() // one walk is one crossing
        }
        return crossed
    }

    private fun afterWaiting(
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

        waitingAt?.let { last ->
            waitingAt = null
            // Moving is only confirmed after a moment, when the user may already be well onto the road.
            val start = track.lastOrNull { it.fix.elapsedMs <= motionSinceMs }?.fix ?: last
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
        return finish(current, fix)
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
        val walked = offsetMetres(start.latitude, start.longitude, fix.latitude, fix.longitude)

        return best(attempt.directed.mapNotNull { directed ->
            val end = directed.locate(walked)
            val length = directed.axis.length
            val moved = (walked dot directed.axis) / length
            val error = angleBetween(walked.bearing, directed.axis.bearing)
            if (end.y / length < SensingConfig.CROSSED_FRACTION ||
                moved < max(length * SensingConfig.MOVED_FRACTION, SensingConfig.MIN_MOVED_M) ||
                error > SensingConfig.MAX_TRACK_ERROR_DEG ||
                abs(end.x) > max(SensingConfig.WAIT_RADIUS_M / 2, fix.accuracy.toDouble())
            ) {
                null
            } else {
                fit(directed, attempt.startedMs, fix.elapsedMs, attempt.waitMs, error, end.x)
            }
        })
    }

    /** A crossing the recent track runs along from kerb to kerb, whether or not the user waited. */
    private fun alongTrack(signalled: List<Crossing>): Crossed? {
        val here = track.last().fix
        return best(
            signalled
                .flatMap { it.directedFrom(here.latitude, here.longitude) }
                .filter { it.far.length <= SensingConfig.MATCH_RADIUS_M }
                .mapNotNull { walkedAlong(it, here) }
        )
    }

    /** Goes back from [here], which [directed] is relative to, until the track is at the near kerb. */
    private fun walkedAlong(directed: DirectedCrossing, here: Fix): Fit? {
        val length = directed.axis.length
        val margin = minOf(
            length * (1 - SensingConfig.CROSSED_FRACTION),
            (length - SensingConfig.DIRECT_MIN_TRACK_M) / 2 // negative: start before and end beyond the kerbs
        )
        val positions = track.map {
            directed.locate(offsetMetres(here.latitude, here.longitude, it.fix.latitude, it.fix.longitude))
        }
        val asides = mutableListOf<Double>()
        var end: Pair<Fix, Vec>? = null
        var later = here
        var waitingUntilMs: Long? = null

        for (i in track.indices.reversed()) {
            val step = track[i]
            val fix = step.fix
            // Averaged with its neighbours, so one stray fix does not decide where the walk began or ended.
            val around = positions.subList(max(0, i - 1), minOf(positions.size, i + 2))
            val at = Vec(around.sumOf { it.x } / around.size, around.sumOf { it.y } / around.size)
            if (later.elapsedMs - fix.elapsedMs > SensingConfig.DIRECT_MAX_GAP_MS ||
                fix.accuracy > SensingConfig.DIRECT_MAX_FIX_ERROR_M ||
                abs(at.x) > max(SensingConfig.DIRECT_MAX_ASIDE_M, fix.accuracy.toDouble())
            ) {
                return null
            }
            asides += at.x
            later = fix

            if (at.y >= length - margin) end = fix to at
            val (endFix, endAt) = end ?: return null // not across yet
            if (at.y <= margin) {
                val walked = endAt - at
                val speed = walked.y / ((endFix.elapsedMs - fix.elapsedMs) / 1000.0)
                val error = angleBetween(walked.bearing, 0.0) // the axis is north in this frame
                val aside = asides.average()
                if (speed !in SensingConfig.MIN_CROSSING_SPEED..SensingConfig.DIRECT_MAX_SPEED ||
                    error > SensingConfig.MAX_TRACK_ERROR_DEG ||
                    abs(aside) > SensingConfig.DIRECT_MAX_ASIDE_M
                ) {
                    return null
                }
                val wait = attempt?.takeIf { waited ->
                    waited.startedMs <= endFix.elapsedMs && waited.directed.any {
                        it.crossing.id == directed.crossing.id && it.direction == directed.direction
                    }
                }
                return fit(
                    directed, wait?.startedMs ?: fix.elapsedMs, endFix.elapsedMs, wait?.waitMs ?: 0, error, aside
                )
            }

            if ((fix.speed ?: 0f) > SensingConfig.DIRECT_MAX_SPEED) return null
            // Pausing on the way is fine; stopping there, e.g. on an island, is not one crossing.
            if (step.waiting) {
                val until = waitingUntilMs ?: fix.elapsedMs.also { waitingUntilMs = it }
                if (until - fix.elapsedMs >= SensingConfig.MIN_WAIT_MS) return null
            } else {
                waitingUntilMs = null
            }
        }
        return null
    }

    /** The best fit, if it clearly beats the others. */
    private fun best(fits: List<Fit>): Crossed? {
        val best = fits.maxByOrNull { it.score } ?: return null
        val confidence = best.score / fits.sumOf { it.score }
        if (confidence < SensingConfig.MATCH_MIN_CONFIDENCE) return null
        return best.crossed.copy(confidence = best.score * confidence)
    }

    private fun fit(
        directed: DirectedCrossing,
        startedMs: Long,
        endedMs: Long,
        waitMs: Long,
        error: Double,
        aside: Double
    ): Fit {
        val score = exp(-(error / 25).let { it * it } - (aside / 8).let { it * it })
        return Fit(Crossed(directed.crossing, directed.direction, startedMs, endedMs, waitMs, score), score)
    }

    /** A position as metres to the right of the crossing (x) and along it from the near kerb (y). */
    private fun DirectedCrossing.locate(position: Vec): Vec {
        val fromKerb = position - near
        return Vec(
            x = (fromKerb.x * axis.y - fromKerb.y * axis.x) / axis.length,
            y = (fromKerb dot axis) / axis.length
        )
    }
}
