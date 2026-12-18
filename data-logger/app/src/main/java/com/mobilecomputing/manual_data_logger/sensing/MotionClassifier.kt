package com.mobilecomputing.manual_data_logger.sensing

/**
 * Waiting, walking or running, from the rhythm of steps and GPS speed.
 *
 * Steps decide when there are any: GPS lags, and can report a user in mid-crossing as standing still.
 * It settles the rest, such as a phone being handled, or a ride.
 * A change must hold for a moment before it counts, and [sinceMs] is when it actually began.
 */
class MotionClassifier {
    private val gait = Gait()
    private var speed: Float? = null
    private var speedMs = 0L
    private var pending: Motion? = null
    private var pendingSinceMs = 0L

    var motion = Motion.UNKNOWN
        private set
    var sinceMs = 0L
        private set

    /** What the accelerometer felt at the last update, null if it is off. */
    var shaking: Shaking? = null
        private set

    fun onAccelerometer(elapsedMs: Long, magnitude: Float) = gait.onSample(elapsedMs, magnitude)

    fun onFix(fix: Fix) {
        speed = fix.speed
        speedMs = fix.elapsedMs
    }

    fun update(nowMs: Long): Motion {
        val shaking = gait.state(nowMs)
        this.shaking = shaking
        val observed = classify(shaking, nowMs)
        when {
            observed == motion -> pending = null
            observed != pending -> {
                pending = observed
                pendingSinceMs = nowMs
            }
        }
        val next = pending
        if (next != null && (motion == Motion.UNKNOWN || nowMs - pendingSinceMs >= SensingConfig.MOTION_HOLD_MS)) {
            // Walking to running is still one stretch of movement.
            if (!(motion.isMoving && next.isMoving)) {
                val began = if (shaking == null) pendingSinceMs else minOf(pendingSinceMs, gait.since(next.isMoving))
                sinceMs = maxOf(sinceMs, began)
            }
            motion = next
            pending = null
        }
        return motion
    }

    private fun classify(shaking: Shaking?, nowMs: Long): Motion {
        val v = speed?.takeIf { nowMs - speedMs <= SensingConfig.SPEED_MAX_AGE_MS }?.toDouble()
        val moving = when {
            shaking == Shaking.STEPS -> true
            v != null && v >= SensingConfig.CERTAIN_MOVING_SPEED -> true
            shaking == Shaking.NONE -> false
            v != null && v <= SensingConfig.STILL_SPEED -> false
            v != null && v >= SensingConfig.MOVING_SPEED -> true
            else -> return motion
        }
        return when {
            !moving -> Motion.WAITING
            v != null && v >= SensingConfig.RUNNING_SPEED -> Motion.RUNNING
            else -> Motion.WALKING
        }
    }
}
