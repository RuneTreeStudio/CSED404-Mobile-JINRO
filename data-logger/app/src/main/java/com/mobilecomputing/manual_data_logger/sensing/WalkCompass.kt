package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.angleBetween
import com.mobilecomputing.manual_data_logger.geo.normalizeDegrees
import kotlin.math.abs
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

/** Whether the phone is held as one reads it: its sides level, and its top neither down nor straight up. */
fun isHeldToRead(rotation: FloatArray) = abs(rotation[6]) < 0.5f && rotation[7] in -0.2f..0.9f

/**
 * Tells which way the user walks from how their phone is turned, for when GPS cannot.
 *
 * In the hand, the phone points ahead. In a pocket it points anywhere, but the angle between it and the
 * walk stays the same until it is taken out. That angle is learned by comparing with GPS on straight
 * stretches: just after a turn GPS still points the old way, and does not say so.
 *
 * Two sensors tell how the phone is turned. The compass knows where north is, but can be wrong for
 * minutes: on a real walk it showed west all the way around a crossroads. The gyroscope only knows how
 * much the phone turned, but is right about that. So the compass is checked against it, and each learns
 * its own angle.
 */
class WalkCompass {
    private class Direction(val elapsedMs: Long, val degrees: Double)

    private class Sample(val elapsedMs: Long, val compass: Double, val gyro: Double?, val heldToRead: Boolean)

    /** A time during which the phone was carried the same way, and the gyroscope did not start over. */
    private class Hold(val sinceMs: Long, val inHand: Boolean) {
        var untilMs = Long.MAX_VALUE
        val byCompass = ArrayDeque<Direction>()
        val byGyro = ArrayDeque<Direction>()
        val learned get() = maxOf(byCompass.size, byGyro.size)
    }

    private val phone = ArrayDeque<Sample>()
    private val courses = ArrayDeque<Direction>()
    private val holds = ArrayDeque(listOf(Hold(0, inHand = false)))
    private var gyroSinceMs = 0L
    private var lastLearnedMs = 0L

    /** How many seconds of straight walking it has learned from since the phone was last moved. */
    val learned: Int get() = holds.last().learned

    /**
     * @param compass the direction of the phone from magnetic north, see [phoneDirection]
     * @param gyro the same from the gyroscope, from anywhere. Null if the phone has none.
     * @param heldToRead see [isHeldToRead]. In the hand, the phone then points where the user goes.
     */
    fun onYaw(elapsedMs: Long, compass: Float, gyro: Float? = null, heldToRead: Boolean = true) {
        val last = phone.lastOrNull()
        if (last == null || elapsedMs - last.elapsedMs > SENSORS_OFF_MS) {
            // The gyroscope may now count from elsewhere. North has not moved.
            val before = holds.last()
            begin(Hold(elapsedMs, before.inHand).apply { byCompass += before.byCompass })
            gyroSinceMs = elapsedMs
        }
        phone.addLast(Sample(elapsedMs, compass.toDouble(), gyro?.toDouble(), heldToRead))
        while (elapsedMs - phone.first().elapsedMs > KEPT_MS) phone.removeFirst()
        while (elapsedMs - KEPT_MS > holds.first().untilMs) holds.removeFirst()
    }

    fun onFix(fix: Fix) {
        val course = fix.course ?: return
        if ((fix.speed ?: 0f) < SensingConfig.COURSE_MIN_SPEED) return
        courses.addLast(Direction(fix.elapsedMs, course.toDouble()))
        while (fix.elapsedMs - courses.first().elapsedMs > SensingConfig.COURSE_WINDOW_MS) courses.removeFirst()
    }

    /** The phone was taken out or put away: it is no longer at the same angle. */
    fun onMoved(nowMs: Long, inHand: Boolean) = begin(Hold(nowMs, inHand))

    private fun begin(hold: Hold) {
        holds.last().untilMs = hold.sinceMs
        holds.addLast(hold)
    }

    /** Call about once a second. */
    fun learn(nowMs: Long, motion: Motion, motionSinceMs: Long) {
        val hold = holds.last()
        val straightSince = nowMs - SensingConfig.STRAIGHT_MS
        if (motion != Motion.WALKING || maxOf(motionSinceMs, hold.sinceMs) > straightSince ||
            nowMs - lastLearnedMs < 1_000
        ) {
            return
        }
        val quarters = phone.filter { it.elapsedMs > straightSince }
            .groupBy { (it.elapsedMs - straightSince - 1) * 4 / SensingConfig.STRAIGHT_MS }
            .values.map { quarter -> mean(quarter.map { it.gyro ?: it.compass }) }
        val overall = mean(quarters.map { it.degrees })
        val isStraight = quarters.size == 4 && quarters.all {
            it.agreement >= 0.8 && angleBetween(it.degrees, overall.degrees) <= SensingConfig.STRAIGHT_TURN_DEG
        }
        if (!isStraight) return

        val recent = nowMs - SensingConfig.COURSE_WINDOW_MS
        val course = mean(courses.filter { it.elapsedMs > recent }.map { it.degrees })
        if (courses.count { it.elapsedMs > recent } < MIN_SAMPLES || course.agreement < 0.97) return
        lastLearnedMs = nowMs
        val walked = phone.filter { it.elapsedMs > recent }
        hold.byCompass.learn(nowMs, course.degrees - mean(walked.map { it.compass }).degrees)
        val gyro = walked.mapNotNull { it.gyro }
        if (gyro.size == walked.size) hold.byGyro.learn(nowMs, course.degrees - mean(gyro).degrees)
    }

    private fun ArrayDeque<Direction>.learn(nowMs: Long, degrees: Double) {
        addLast(Direction(nowMs, normalizeDegrees(degrees)))
        while (size > SensingConfig.ANGLES_KEPT) removeFirst()
    }

    /** Which way the user walked between two moments, or null if that is not known well enough. */
    fun direction(fromMs: Long, toMs: Long, declination: Float = 0f): Heading? {
        val (hold, samples) = carried(fromMs, toMs) ?: return null
        val turns = compassTurns(samples)
        val gyro = samples.mapNotNull { it.gyro }
        val compass = steady(samples.map { it.compass })
        if (compass != null && pointsAhead(hold, samples)) {
            return heading(compass + declination, SensingConfig.HAND_SIGMA_DEG)
        }
        val byGyro = if (gyro.size == samples.size) {
            // It drifts by a degree or so per minute.
            learned(hold.byGyro.filter { it.elapsedMs > fromMs - GYRO_DRIFTS_MS }, steady(gyro))
        } else {
            null
        }
        // Only the gyroscope is left to go by, which takes more evidence.
        if (hold.inHand) return byGyro?.takeIf { hold.byGyro.size >= SensingConfig.ANGLES_ENOUGH }
        if (turns == false) return byGyro
        val byCompass = learned(hold.byCompass, compass)
        if (byGyro == null || byCompass == null) return byGyro ?: byCompass
        if (angleBetween(byGyro.degrees, byCompass.degrees) > SensingConfig.COMPASSES_APART_DEG) return null
        return byCompass
    }

    /** Whether waiting would not make [direction] much surer. */
    fun isSure(fromMs: Long, toMs: Long): Boolean {
        val (hold, samples) = carried(fromMs, toMs) ?: return false
        return hold.learned >= SensingConfig.ANGLES_ENOUGH || hold.untilMs != Long.MAX_VALUE ||
            pointsAhead(hold, samples)
    }

    /** In the hand, and the compass can be believed. */
    private fun pointsAhead(hold: Hold, samples: List<Sample>) =
        hold.inHand && samples.count { it.heldToRead } >= samples.size * 0.75 && compassTurns(samples) == true

    /**
     * By how many degrees the user turned between two periods, in milliseconds. This needs nothing
     * learned, and no north. Null if the phone says too little, or was moved in between.
     */
    fun turned(before: LongRange, after: LongRange): Double? {
        val (held, first) = carried(before.first, before.last) ?: return null
        val (hold, then) = carried(after.first, after.last) ?: return null
        if (held !== hold) return null
        fun pointed(samples: List<Sample>) = steady(samples.map { it.gyro ?: it.compass })
        return angleBetween(pointed(first) ?: return null, pointed(then) ?: return null)
    }

    /** How the phone was turned between two moments. If it was moved in between, where it was longest. */
    private fun carried(fromMs: Long, toMs: Long): Pair<Hold, List<Sample>>? = holds
        .map { hold -> hold to phone.filter { it.elapsedMs in maxOf(fromMs, hold.sinceMs)..minOf(toMs, hold.untilMs) } }
        .maxBy { it.second.size }
        .takeIf { it.second.size >= MIN_SAMPLES }

    /**
     * Whether the compass turned as much as the gyroscope, compared with when the phone last or next
     * pointed another way. Null if that is not known, or the phone has no gyroscope.
     */
    private fun compassTurns(samples: List<Sample>): Boolean? {
        fun apart(sample: Sample) = sample.gyro?.let { sample.compass - it }
        val gyro = samples.mapNotNull { it.gyro }
        if (gyro.size < samples.size || samples.first().elapsedMs < gyroSinceMs) return null
        val now = mean(gyro).degrees
        val expected = mean(samples.mapNotNull(::apart)).degrees
        val others = phone
            .filter { it.elapsedMs >= gyroSinceMs && it.gyro != null && angleBetween(it.gyro, now) >= TURNED_DEG }
            .sortedBy { abs(it.elapsedMs - samples.first().elapsedMs) }
            .take(60)
        if (others.size < 5) return null
        return others.count { angleBetween(apart(it)!!, expected) <= COMPASS_ERROR_DEG } >= others.size * 0.6
    }

    private fun learned(angles: List<Direction>, pointed: Double?): Heading? {
        if (pointed == null || angles.size < SensingConfig.ANGLES_MIN) return null
        val all = angles.map { it.degrees }
        // GPS can be wrong for a while, so most of what was learned has to agree.
        val agreeing = all.map { angle -> all.filter { angleBetween(it, angle) <= SensingConfig.ANGLE_SPREAD_DEG } }
            .maxBy { it.size }
        if (agreeing.size < all.size * 0.6) return null
        // Seconds next to each other share their error, so five of them count as one.
        return heading(pointed + mean(agreeing).degrees, SensingConfig.ANGLE_SIGMA_DEG / sqrt(agreeing.size / 5.0))
    }

    private fun heading(degrees: Double, angleError: Double) = Heading(
        normalizeDegrees(degrees), hypot(SensingConfig.WALK_SIGMA_DEG, angleError), HeadingSource.PHONE
    )

    /** The middle of directions that mostly agree. */
    private fun steady(degrees: List<Double>): Double? {
        val rough = mean(degrees).degrees
        val steady = degrees.filter { angleBetween(it, rough) <= OUTLIER_DEG } // a step can tip the phone over
        return if (steady.size < MIN_SAMPLES || steady.size < degrees.size * 0.75) null else mean(steady).degrees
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
        const val SENSORS_OFF_MS = 3_000L // they are read every second
        const val KEPT_MS = 360_000L // the longest red, and the time to decide
        const val GYRO_DRIFTS_MS = 300_000L
        const val TURNED_DEG = 45.0
        const val COMPASS_ERROR_DEG = 25.0
    }
}
