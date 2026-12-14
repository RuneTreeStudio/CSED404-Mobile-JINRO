package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingGeometry
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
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
 * A phone in a pocket, on a street between tall buildings, as recorded on a real walk: GPS drifts far
 * more than it claims, only follows a few seconds after the user sets off, and turns late.
 *
 * @param angle from the phone's direction to the walk's
 */
class Pocket(val angle: Double, val gpsErrorMetres: Double = 10.0)

/**
 * Moves a simulated user around and feeds the engine what a phone would report.
 *
 * @param samplesPerFix accelerometer samples, 40 ms apart, between two GPS fixes
 * @param pocket null for a phone held in the open
 */
class Walker(
    crossings: List<Crossing>,
    start: Vec,
    seed: Long,
    private val noiseMetres: Double = 2.0,
    private val samplesPerFix: Int = 25,
    var pocket: Pocket? = null,
    var indoors: Boolean = false // no GPS at all
) {
    private val random = Random(seed)
    private var position = start
    private var now = 1_000_000L
    val crossed = mutableListOf<Crossed>()
    val modes = mutableListOf<Mode>()
    val engine = SensingEngine { crossed += it }.apply { setCrossings(crossings) }
    val nowMs get() = now

    private var drift = Vec(0.0, 0.0)
    private var courseError = 0.0
    private var course = 0.0
    private var frozen: Pair<Vec, Int>? = null // where GPS still sees the user, and for how many fixes

    /** For the first [stuckFixes] fixes, GPS still reports the user standing where they set off. */
    fun walkTo(target: Vec, speed: Double = 1.4, stuckFixes: Int = 0) {
        val step = speed * samplesPerFix * 0.04
        var stuck = stuckFixes
        if (pocket != null && resting) frozen = (position + drift) to (4 + random.nextInt(12)) * 25 / samplesPerFix
        resting = false
        val total = (target - position).length
        val origin = position
        val bearing = (target - position).bearing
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

    /** @param facing which way they stand; only a phone in a pocket notices */
    fun wait(seconds: Int, facing: Double? = null) {
        resting = true
        this.facing = facing
        repeat(seconds * 25 / samplesPerFix) { untilNextFix(0.0, 0.0) }
        this.facing = null
    }

    private var facing: Double? = null

    /** Takes the phone in hand without walking: as strong as steps, but without their rhythm. */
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
        pocket?.let {
            pocketFix(it, speed, bearing)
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

    private fun pocketFix(pocket: Pocket, speed: Double, bearing: Double) {
        fun drifted(value: Double, spread: Double, seconds: Double): Double {
            val kept = exp(-samplesPerFix * 0.04 / seconds)
            return value * kept + random.nextGaussian() * spread * sqrt(1 - kept * kept)
        }
        drift = Vec(drifted(drift.x, pocket.gpsErrorMetres, 40.0), drifted(drift.y, pocket.gpsErrorMetres, 40.0))
        courseError = drifted(courseError, 15.0, 10.0)
        if (speed > 0) {
            course += (normalizeDegrees(bearing - course + 180) - 180) * (1 - exp(-samplesPerFix * 0.04 / 6))
            val phone = normalizeDegrees(bearing - pocket.angle + random.nextGaussian() * 15).toFloat()
            engine.onCompass(now, phone, 75f)
            engine.onYaw(now, phone)
        }
        facing?.let {
            engine.onYaw(now, normalizeDegrees(it - pocket.angle + random.nextGaussian() * 3).toFloat())
        }
        if (indoors) {
            engine.refresh(now)
            return
        }
        val held = frozen?.takeIf { it.second > 0 }
        frozen = held?.let { it.first to it.second - 1 }
        val seen = held?.first ?: (position + drift)
        val moving = speed > 0 && held == null
        engine.onFix(
            fix(
                seen.x, seen.y, now, accuracy = 3f,
                speed = if (moving) speed.toFloat() else 0.1f,
                course = if (moving) normalizeDegrees(course + courseError).toFloat() else null
            )
        )
    }
}
