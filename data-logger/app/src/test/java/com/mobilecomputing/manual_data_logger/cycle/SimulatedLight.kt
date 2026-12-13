package com.mobilecomputing.manual_data_logger.cycle

import com.mobilecomputing.manual_data_logger.sensing.latLon
import java.util.Random

/** Midnight on Monday 7 December 2026, in Korea. */
const val MONDAY_MS = 1_796_569_200_000L
const val MINUTE_MS = 60_000L
const val HOUR_MS = 60 * MINUTE_MS

/** [day] 0 is a Monday, 5 a Saturday, 6 a Sunday, 7 the next Monday. */
fun at(day: Int, hour: Int, minute: Double = 0.0): Long =
    MONDAY_MS + (day * 24 + hour) * HOUR_MS + (minute * MINUTE_MS).toLong()

/** A real light, and what the app would log of it. [start] is in seconds after midnight, every day. */
class SimulatedLight(val cycle: Int, val start: Int, val green: Int, seed: Long = 0) {
    private val random = Random(seed)

    fun phase(ms: Long): Double = (LightTime(ms).secondOfDay - start).mod(cycle.toDouble())
    fun isGreen(ms: Long) = phase(ms) < green

    /** The log of someone reaching the kerb at [ms] and crossing as soon as they can. */
    fun cross(ms: Long): Observation {
        if (phase(ms) < green - 5) return Observation.Green(ms)
        val turned = ms + ((cycle - phase(ms)) * 1000).toLong()
        return Observation.SetOff(turned + 500 + random.nextInt(3_500), ms)
    }

    /** Someone crossing back and forth for about 40 minutes. */
    fun visit(day: Int, hour: Int): List<Observation> =
        listOf(0.0, 5.2, 9.1, 17.7, 26.3, 38.9).map { cross(at(day, hour, it)) }
}

fun logs(observations: List<Observation>, id: String = "light", east: Double = 0.0, length: Double = 18.0): LightLogs {
    val (latitude, longitude) = latLon(east, 0.0)
    return LightLogs(id, latitude, longitude, length, observations.sortedBy { it.atMs })
}

fun patternsOf(observations: List<Observation>): List<CyclePattern> =
    PatternFinder.find(listOf(logs(observations))).getValue("light").patterns
