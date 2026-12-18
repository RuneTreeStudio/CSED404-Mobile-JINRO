package com.mobilecomputing.manual_data_logger.sensing

/**
 * Tells a ride from a walk, so that a bus or a scooter stopping at a light and setting off again is not taken for a
 * pedestrian who waited for the green.
 *
 * Faster than anyone walks means a vehicle. Running pace without steps is a scooter, or a runner whose phone in a bag
 * does not feel the steps: their light is not inferred either, since a missed green costs less than a false one.
 */
class VehicleGuard {
    private class Sample(val ms: Long, val speed: Float, val steps: Boolean?)

    private val samples = ArrayDeque<Sample>()
    private var lastFastMs: Long? = null
    private var walkedSinceFast = false

    /** @param shaking what the accelerometer felt lately, null if it is off */
    fun onFix(fix: Fix, shaking: Shaking?) {
        val speed = fix.speed ?: return
        val steps = shaking?.let { it == Shaking.STEPS }
        samples.addLast(Sample(fix.elapsedMs, speed, steps))
        while (samples.first().ms < fix.elapsedMs - SensingConfig.VEHICLE_KEPT_MS) samples.removeFirst()
        if (speed > SensingConfig.VEHICLE_SPEED) {
            lastFastMs = fix.elapsedMs
            walkedSinceFast = false
        } else if (steps == true) {
            walkedSinceFast = true
        }
    }

    /** Riding now: fast lately, and no steps since. */
    fun inVehicle(nowMs: Long): Boolean {
        val fast = lastFastMs ?: return false
        return !walkedSinceFast && nowMs - fast <= SensingConfig.VEHICLE_HOLD_MS
    }

    /** Whether enough of the ride after [crossed] is known to judge it. */
    fun canJudge(crossed: Crossed, nowMs: Long) = nowMs >= crossed.startedMs + SensingConfig.VEHICLE_AFTER_MS

    /** Whether [crossed] was a vehicle stopping and setting off rather than someone on foot. */
    fun byVehicle(crossed: Crossed): Boolean {
        val after = crossed.startedMs + SensingConfig.VEHICLE_AFTER_MS
        val around = (crossed.startedMs - crossed.waitMs - SensingConfig.VEHICLE_BEFORE_MS)..after
        if (samples.any { it.ms in around && it.speed > SensingConfig.VEHICLE_SPEED }) return true
        val riding = samples.count {
            it.ms in crossed.startedMs..after && it.speed > SensingConfig.NO_STEPS_SPEED && it.steps == false
        }
        return riding >= SensingConfig.RIDING_FIXES
    }
}
