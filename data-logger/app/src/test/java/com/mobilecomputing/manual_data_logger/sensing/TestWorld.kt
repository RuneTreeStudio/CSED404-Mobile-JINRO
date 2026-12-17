package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingGeometry
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.destination
import com.mobilecomputing.manual_data_logger.geo.normalizeDegrees
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

const val LAT0 = 36.0145
const val LON0 = 129.3255

private operator fun Vec.plus(other: Vec) = Vec(x + other.x, y + other.y)

fun latLon(east: Double, north: Double): Pair<Double, Double> =
    destination(LAT0, LON0, Vec(east, north).bearing, Vec(east, north).length)

/** A crossing from kerb A to kerb B, in metres east and north of the test origin. */
fun crossing(id: String, a: Vec, b: Vec, signal: SignalStatus = SignalStatus.TAGGED): Crossing {
    val (latA, lonA) = latLon(a.x, a.y)
    val (latB, lonB) = latLon(b.x, b.y)
    return Crossing(id, latA, lonA, latB, lonB, signal, CrossingGeometry.MAPPED)
}

fun fix(
    east: Double,
    north: Double,
    ms: Long = 0,
    accuracy: Float = 5f,
    speed: Float? = 0f,
    course: Float? = null
): Fix {
    val (lat, lon) = latLon(east, north)
    return Fix(ms, lat, lon, accuracy, speed, course)
}

fun pohangCrossings(): List<Crossing> =
    File("src/main/assets/pohang_crossings.tsv").useLines { Crossing.parseTsv(it) }

/**
 * GPS as recorded on real walks. Between tall buildings it drifts far more than it claims, only notices
 * after a while that the user set off, then takes long to catch up with their position and direction.
 */
enum class Gps(val errorMetres: Double, val lagSeconds: Double, val noticesSeconds: IntRange) {
    OPEN(2.0, 1.5, 1..4),
    STREET(8.0, 12.0, 4..15)
}

/**
 * @param angle from the phone's direction to the walk's
 * @param inHand with the screen on, rather than in a pocket with the screen off
 * @param compassStuck it shows about the same direction however the phone is turned
 */
class Phone(
    val angle: Double,
    val inHand: Boolean = false,
    val gps: Gps = Gps.STREET,
    val compassStuck: Boolean = false,
    val hasGyro: Boolean = true,
    val heldToRead: Boolean = true
)

/**
 * Moves a simulated user around and feeds the engine what a phone would report.
 *
 * @param samplesPerFix accelerometer samples, 40 ms apart, between two GPS fixes
 * @param phone null for good GPS and nothing to tell how the phone is turned
 */
class Walker(
    crossings: List<Crossing>,
    start: Vec,
    seed: Long,
    private val noiseMetres: Double = 2.0,
    private val samplesPerFix: Int = 25,
    phone: Phone? = null,
    var indoors: Boolean = false // no GPS at all
) {
    private val random = Random(seed)
    private var position = start
    private var now = 1_000_000L
    val crossed = mutableListOf<Crossed>()
    val modes = mutableListOf<Mode>()
    val engine = SensingEngine { crossed += it }.apply { setCrossings(crossings) }
    val nowMs get() = now

    /** Changing it moves the phone: from the hand to a pocket, for instance. */
    var phone = phone
        set(value) {
            field = value
            if (value != null) engine.setScreenOn(value.inHand)
        }

    init {
        if (phone != null) engine.setScreenOn(phone.inHand)
    }

    private val gyroOrigin = random.nextDouble() * 360
    private var standing = 0.0 // which way the user faces
    private var drift = Vec(0.0, 0.0)
    private var courseError = 0.0
    private var course = 0.0
    private var followed = start // where GPS sees the user, but for its drift
    private var stuckUntilMs = 0L

    /** For the first [stuckFixes] fixes, GPS still reports the user standing where they set off. */
    fun walkTo(target: Vec, speed: Double = 1.4, stuckFixes: Int = 0) {
        val step = speed * samplesPerFix * 0.04
        var stuck = stuckFixes
        phone?.gps?.noticesSeconds?.let {
            if (resting) stuckUntilMs = now + (it.first + random.nextInt(it.last - it.first + 1)) * 1_000
        }
        resting = false
        val total = (target - position).length
        val origin = position
        val bearing = (target - position).bearing
        standing = bearing
        var done = 0.0
        while (done < total) {
            done = minOf(total, done + step)
            position = Vec(
                origin.x + (target.x - origin.x) * done / total,
                origin.y + (target.y - origin.y) * done / total
            )
            if (stuck-- > 0) untilNextFix(speed, bearing, seenAt = origin, seenSpeed = 0.0)
            else untilNextFix(speed, bearing)
        }
    }

    /** @param facing which way they stand, by default the way they came */
    fun wait(seconds: Int, facing: Double = standing) {
        resting = true
        standing = facing
        repeat(seconds * 25 / samplesPerFix) { untilNextFix(0.0, 0.0) }
    }

    /** Moves the phone without walking: as strong as steps, but without their rhythm. */
    fun handle(seconds: Int) {
        handling = true
        wait(seconds)
        handling = false
    }

    /** A number that depends on the seed, to vary a scenario with it. */
    fun drawn(): Int = random.nextInt(1_000_000)

    private var resting = true
    private var handling = false

    private fun untilNextFix(
        speed: Double,
        bearing: Double,
        seenAt: Vec = position,
        seenSpeed: Double = speed
    ) {
        repeat(samplesPerFix) {
            now += 40
            val shake = when {
                speed > 0 -> 4 * sin(2 * PI * 2 * now / 1000.0)
                handling -> 3 * random.nextGaussian()
                else -> 0.0
            }
            engine.onAccelerometer(now, (9.81 + shake + random.nextGaussian() * 0.1).toFloat())
        }
        phone?.let {
            phoneFix(it, speed, bearing)
            modes += engine.state.mode
            return
        }
        val reported = maxOf(0.0, seenSpeed + random.nextGaussian() * 0.1)
        engine.onFix(
            fix(
                seenAt.x + random.nextGaussian() * noiseMetres,
                seenAt.y + random.nextGaussian() * noiseMetres,
                now,
                speed = reported.toFloat(),
                course = if (seenSpeed > 0) {
                    normalizeDegrees(bearing + random.nextGaussian() * 8).toFloat()
                } else {
                    null
                }
            )
        )
        modes += engine.state.mode
    }

    private fun phoneFix(phone: Phone, speed: Double, bearing: Double) {
        fun drifted(value: Double, spread: Double, seconds: Double): Double {
            val kept = exp(-samplesPerFix * 0.04 / seconds)
            return value * kept + random.nextGaussian() * spread * sqrt(1 - kept * kept)
        }
        val gps = phone.gps
        drift = Vec(drifted(drift.x, gps.errorMetres, 40.0), drifted(drift.y, gps.errorMetres, 40.0))
        courseError = drifted(courseError, 15.0, 10.0)
        val stuck = now < stuckUntilMs
        if (!stuck) {
            val caughtUp = 1 - exp(-samplesPerFix * 0.04 / gps.lagSeconds)
            followed = Vec(
                followed.x + (position.x - followed.x) * caughtUp,
                followed.y + (position.y - followed.y) * caughtUp
            )
            if (speed > 0) course += (normalizeDegrees(bearing - course + 180) - 180) * caughtUp
        }

        wobble = drifted(wobble, if (phone.inHand) 8.0 else 0.0, 30.0)
        val swing = if (speed == 0.0) 3.0 else if (phone.inHand) 6.0 else 15.0
        val turned = standing - phone.angle + wobble + random.nextGaussian() * swing
        val compass = if (phone.compassStuck) 270 + 12 * sin(Math.toRadians(turned)) else turned + random.nextGaussian() * 5
        val gyro = if (phone.hasGyro) normalizeDegrees(turned + gyroOrigin + now / 60_000.0).toFloat() else null
        engine.onCompass(now, normalizeDegrees(compass).toFloat(), if (phone.inHand) 20f else 75f)
        engine.onYaw(now, normalizeDegrees(compass).toFloat(), gyro, phone.heldToRead)

        if (indoors) {
            engine.refresh(now)
            return
        }
        val seen = followed + drift
        val moving = speed > 0 && !stuck
        engine.onFix(
            fix(
                seen.x, seen.y, now, accuracy = 3f,
                speed = if (moving) speed.toFloat() else 0.1f,
                course = if (moving) normalizeDegrees(course + courseError).toFloat() else null
            )
        )
    }

    private var wobble = 0.0 // of the hand
}
