package com.mobilecomputing.manual_data_logger.sensing

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The direction of the phone in any position, as east and north.
 *
 * It is that of a line halfway between the top of the phone and its back. The top alone points nowhere
 * when the phone is upright, and tips over with each step; this line stays away from the vertical both
 * flat and upright.
 *
 * @param rotation from the phone's axes to east, north and up, as SensorManager gives it
 */
fun phoneDirection(rotation: FloatArray) =
    Vec((rotation[1] - rotation[2]).toDouble(), (rotation[4] - rotation[5]).toDouble())

/**
 * Tells which way the user walks from a phone in their pocket.
 *
 * Its compass shows the phone's direction, not the walk's. But the angle between the two stays the same
 * until the phone is taken out, so it can be learned by comparing with GPS on straight stretches. Just
 * after a turn GPS still points the old way, and does not say so.
 */
class PocketCompass {
    private class Sample(val elapsedMs: Long, val degrees: Double)

    private val phone = ArrayDeque<Sample>()
    private val courses = ArrayDeque<Sample>()
    private val angles = ArrayDeque<Double>()
    private var lastLearnedMs = 0L

    /** How many seconds of straight walking it has learned from. */
    val learned: Int get() = angles.size

    /** @param degrees the direction of some fixed axis of the phone, see CompassService.takeYaw */
    fun onYaw(elapsedMs: Long, degrees: Float) =
        phone.add(Sample(elapsedMs, degrees.toDouble()), keepMs = SensingConfig.SET_OFF_DECIDED_MS + 30_000)

    fun onFix(fix: Fix) {
        val course = fix.course ?: return
        if ((fix.speed ?: 0f) >= SensingConfig.COURSE_MIN_SPEED) {
            courses.add(Sample(fix.elapsedMs, course.toDouble()), keepMs = SensingConfig.COURSE_WINDOW_MS)
        }
    }

    /** The phone was taken out: it will not go back at the same angle. */
    fun reset() {
        angles.clear()
        phone.clear()
        courses.clear()
    }

    /** Call about once a second. */
    fun learn(nowMs: Long, motion: Motion, motionSinceMs: Long) {
        val straightSince = nowMs - SensingConfig.STRAIGHT_MS
        if (motion != Motion.WALKING || motionSinceMs > straightSince || nowMs - lastLearnedMs < 1_000) return
        val quarters = phone.filter { it.elapsedMs > straightSince }
            .groupBy { (it.elapsedMs - straightSince - 1) * 4 / SensingConfig.STRAIGHT_MS }
            .values.map { quarter -> mean(quarter.map { it.degrees }) }
        val overall = mean(quarters.map { it.degrees })
        val isStraight = quarters.size == 4 && quarters.all {
            it.agreement >= 0.8 && angleBetween(it.degrees, overall.degrees) <= SensingConfig.STRAIGHT_TURN_DEG
        }
        if (!isStraight) return

        val recent = nowMs - SensingConfig.COURSE_WINDOW_MS
        val course = courses.filter { it.elapsedMs > recent }.map { it.degrees }
        val walked = phone.filter { it.elapsedMs > recent }.map { it.degrees }
        if (course.size < MIN_SAMPLES || mean(course).agreement < 0.97) return
        lastLearnedMs = nowMs
        angles.addLast(normalizeDegrees(mean(course).degrees - mean(walked).degrees))
        while (angles.size > SensingConfig.ANGLES_KEPT) angles.removeFirst()
    }

    /** Which way the user walked between two moments, or null if that is not known well enough. */
    fun direction(fromMs: Long, toMs: Long): Heading? {
        if (angles.size < SensingConfig.ANGLES_MIN) return null
        // GPS can be wrong for a while, so most of what was learned has to agree.
        val agreeing = angles.map { angle -> angles.filter { angleBetween(it, angle) <= SensingConfig.ANGLE_SPREAD_DEG } }
            .maxBy { it.size }
        if (agreeing.size < angles.size * 0.6) return null

        val pointed = pointed(fromMs, toMs) ?: return null
        // Seconds next to each other share their error, so five of them count as one.
        val angleError = SensingConfig.ANGLE_SIGMA_DEG / sqrt(agreeing.size / 5.0)
        return Heading(
            normalizeDegrees(pointed + mean(agreeing).degrees),
            hypot(SensingConfig.WALK_SIGMA_DEG, angleError),
            HeadingSource.POCKET
        )
    }

    /**
     * Whether the user set off the opposite way from where they stood facing. Nobody waits for a light
     * with their back to the road. This needs nothing learned; false if the phone says too little.
     */
    fun turnedBack(setOffMs: Long): Boolean {
        val before = pointed(setOffMs - 8_000, setOffMs - 1_000) ?: return false
        val after = pointed(setOffMs + 1_000, setOffMs + SensingConfig.SET_OFF_DIRECTION_MS) ?: return false
        return angleBetween(before, after) > SensingConfig.TURNED_BACK_DEG
    }

    /** Where the phone pointed between two moments, if it was steady. */
    private fun pointed(fromMs: Long, toMs: Long): Double? {
        val all = phone.filter { it.elapsedMs in fromMs..toMs }.map { it.degrees }
        val rough = mean(all).degrees
        val steady = all.filter { angleBetween(it, rough) <= OUTLIER_DEG } // a step can tip the phone over
        return if (steady.size < MIN_SAMPLES || steady.size < all.size * 0.75) null else mean(steady).degrees
    }

    private fun ArrayDeque<Sample>.add(sample: Sample, keepMs: Long) {
        addLast(sample)
        while (sample.elapsedMs - first().elapsedMs > keepMs) removeFirst()
    }

    /** @property agreement 1 if all directions are the same, 0 if they cancel out */
    private class Mean(val degrees: Double, val agreement: Double)

    private fun mean(directions: List<Double>): Mean {
        if (directions.isEmpty()) return Mean(0.0, 0.0)
        val sum = Vec(
            directions.sumOf { sin(Math.toRadians(it)) } / directions.size,
            directions.sumOf { cos(Math.toRadians(it)) } / directions.size
        )
        return Mean(sum.bearing, sum.length)
    }

    private companion object {
        const val MIN_SAMPLES = 4
        const val OUTLIER_DEG = 60.0
    }
}
