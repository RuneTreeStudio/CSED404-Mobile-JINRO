package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * A runner goes east along a road, one position a second, at 3 m/s. A crossing with a light goes across the road at
 * x = 305, from one kerb to the other.
 */
class RunPaceTest {
    private fun point(x: Double, y: Double) =
        GeoPoint(destination(36.03, 129.36, 0.0, y).first, destination(36.03, 129.36, 90.0, x).second)

    private val light = LightLine("osm:way/1", point(305.0, -8.0), point(305.0, 8.0))

    private val samples = mutableListOf<TraceSample>()
    private var ms = 0L
    private var x = 0.0

    private fun run(seconds: Int, speed: Double = 3.0, gpsSpeed: Boolean = true) = repeat(seconds) {
        samples += TraceSample(ms, point(x, 0.0), if (gpsSpeed) speed else null)
        ms += 1000
        x += speed
    }

    private fun wait(seconds: Int, gpsSpeed: Boolean = true, seed: Int = 1) {
        val random = Random(seed)
        repeat(seconds) {
            samples += TraceSample(ms, point(x + random.nextDouble(-2.0, 2.0), random.nextDouble(-2.0, 2.0)), if (gpsSpeed) 0.2 else null)
            ms += 1000
        }
    }

    private fun trace(cuts: List<Long> = emptyList(), startWaits: List<LongRange> = emptyList()) =
        RunTrace(samples.toList(), cuts, startWaits, ms, x)

    @Test
    fun theStops_areFound_andToldApart() {
        wait(20) // the countdown to the best moment to leave
        run(100) // to the light
        wait(60) // at the light
        run(100)
        wait(20) // a stop for a drink, far from any light
        run(30)
        val pace = trace(startWaits = listOf(0L..20_000L)).pace(listOf(light))

        assertEquals(listOf(StopKind.START, StopKind.LIGHT, StopKind.OTHER), pace.stops.map { it.kind })
        assertEquals(20_000.0, pace.stops[0].ms.toDouble(), 1_500.0)
        assertEquals(60_000.0, pace.atLightsMs.toDouble(), 1_500.0)
        assertEquals(1, pace.lightStops)
        assertEquals(20_000.0, pace.otherStopsMs.toDouble(), 1_500.0)
        assertEquals(20_000L, pace.waitingToLeaveMs)
        // The stop at the light is where it was in time.
        assertEquals(120_000.0, pace.stops[1].fromMs.toDouble(), 1_500.0)
    }

    @Test
    fun aStopFarFromTheLight_isNotAtIt() {
        run(50) // to x = 150, 155 m before the crossing
        wait(30)
        run(10)
        assertEquals(listOf(StopKind.OTHER), trace().pace(listOf(light)).stops.map { it.kind })
    }

    @Test
    fun oneWrongSpeed_isNoStop_andOneJumpOfGps_doesNotSplitAStop() {
        run(30)
        samples += TraceSample(ms, point(x, 0.0), 0.0) // GPS said 0 for a second while running
        ms += 1000
        x += 3.0
        run(30)
        wait(15, gpsSpeed = false)
        samples += TraceSample(ms, point(x, 15.0), null) // 15 m away for a second, then back
        ms += 1000
        wait(15, gpsSpeed = false, seed = 2)
        run(20, gpsSpeed = false)
        val stops = trace().pace(emptyList()).stops
        assertEquals(1, stops.size)
        assertEquals(31_000.0, stops.single().ms.toDouble(), 2_000.0)
    }

    @Test
    fun aGapOfGps_orAPause_isNoStop_andBreaksTheLine() {
        run(30)
        ms += 30_000 // no position for 30 s, while running
        x += 90.0
        run(30)
        val cut = ms
        run(30) // the pause was cut out of the time here
        val pace = trace(cuts = listOf(cut - 500)).pace(emptyList())
        assertTrue(pace.stops.isEmpty())
        assertEquals(3, pace.stretches.size)
        assertEquals(listOf(30, 30, 30), pace.stretches.map { it.size })
    }

    @Test
    fun theSpeed_isMeasuredFromThePositions_whenGpsDoesNotSayIt() {
        run(30, speed = 2.5, gpsSpeed = false)
        val speeds = trace().pace(emptyList()).stretches.single().map { it.speed }
        speeds.forEach { assertEquals(2.5, it, 0.05) }
    }
}
