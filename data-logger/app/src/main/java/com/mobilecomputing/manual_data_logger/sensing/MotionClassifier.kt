package com.mobilecomputing.manual_data_logger.sensing

import kotlin.math.sqrt

/**
 * Waiting, walking or running, from accelerometer variance and GPS speed.
 *
 * GPS alone lags and drifts; the accelerometer alone mistakes handling the phone for walking.
 * A change must hold for a moment before it counts, and [sinceMs] is when it actually began.
 */
class MotionClassifier {
    private val samples = ArrayDeque<Pair<Long, Float>>()
    private var speed: Float? = null
    private var speedMs = 0L
    private var pending: Motion? = null
    private var pendingSinceMs = 0L

    var motion = Motion.UNKNOWN
        private set
    var sinceMs = 0L
        private set

    fun onAccelerometer(elapsedMs: Long, magnitude: Float) {
        samples.addLast(elapsedMs to magnitude)
    }

    fun onFix(fix: Fix) {
        speed = fix.speed
        speedMs = fix.elapsedMs
    }

    fun update(nowMs: Long): Motion {
        val observed = classify(nowMs)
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
            if (!(motion.isMoving && next.isMoving)) sinceMs = pendingSinceMs
            motion = next
            pending = null
        }
        return motion
    }

    private fun classify(nowMs: Long): Motion {
        val std = accelerometerStd(nowMs)
        val v = speed?.takeIf { nowMs - speedMs <= SensingConfig.SPEED_MAX_AGE_MS }?.toDouble()
        val moving = when {
            v != null && v >= SensingConfig.CERTAIN_MOVING_SPEED -> true
            v != null && v <= SensingConfig.STILL_SPEED -> false
            std != null && std <= SensingConfig.STILL_ACCEL_STD -> false
            std != null && std >= SensingConfig.MOVING_ACCEL_STD -> true
            v != null && v >= SensingConfig.MOVING_SPEED -> true
            else -> return motion
        }
        return when {
            !moving -> Motion.WAITING
            v != null && v >= SensingConfig.RUNNING_SPEED -> Motion.RUNNING
            else -> Motion.WALKING
        }
    }

    /** Null when the sensor is off or has only just started. */
    private fun accelerometerStd(nowMs: Long): Double? {
        while (samples.isNotEmpty() && nowMs - samples.first().first > SensingConfig.ACCEL_WINDOW_MS) {
            samples.removeFirst()
        }
        if (samples.size < SensingConfig.ACCEL_MIN_SAMPLES) return null
        val mean = samples.sumOf { it.second.toDouble() } / samples.size
        return sqrt(samples.sumOf { (it.second - mean) * (it.second - mean) } / samples.size)
    }
}
