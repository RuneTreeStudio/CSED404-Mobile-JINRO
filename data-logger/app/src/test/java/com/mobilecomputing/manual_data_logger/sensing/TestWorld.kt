package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingGeometry
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

const val LAT0 = 36.0145
const val LON0 = 129.3255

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
 * Moves a simulated user around and feeds the engine what a phone would report.
 *
 * @param samplesPerFix accelerometer samples, 40 ms apart, between two GPS fixes
 */
class Walker(
    crossings: List<Crossing>,
    start: Vec,
    seed: Long,
    private val noiseMetres: Double = 2.0,
    private val samplesPerFix: Int = 25
) {
    private val random = Random(seed)
    private var position = start
    private var now = 1_000_000L
    val crossed = mutableListOf<Crossed>()
    val modes = mutableListOf<Mode>()
    val engine = SensingEngine { crossed += it }.apply { setCrossings(crossings) }
    val nowMs get() = now

    /** For the first [stuckFixes] fixes, GPS still reports the user standing where they set off. */
    fun walkTo(target: Vec, speed: Double = 1.4, stuckFixes: Int = 0) {
        val step = speed * samplesPerFix * 0.04
        var stuck = stuckFixes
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

    fun wait(seconds: Int) = repeat(seconds * 25 / samplesPerFix) { untilNextFix(0.0, 0.0) }

    private fun untilNextFix(
        speed: Double,
        bearing: Double,
        seenAt: Vec = position,
        seenSpeed: Double = speed
    ) {
        repeat(samplesPerFix) {
            now += 40
            val shake = if (speed > 0) 4 * sin(2 * PI * 2 * now / 1000.0) else 0.0
            engine.onAccelerometer(now, (9.81 + shake + random.nextGaussian() * 0.1).toFloat())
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
}
