package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * A road runs east-west, 16 m wide, between y = -8 and y = 8. Its crossing at x = 0 goes from the south kerb to the
 * north one.
 */
class TrackLightsTest {
    private fun point(x: Double, y: Double) =
        GeoPoint(destination(36.03, 129.36, 0.0, y).first, destination(36.03, 129.36, 90.0, x).second)

    private val light = LightLine("osm:way/1", point(0.0, -8.0), point(0.0, 8.0))

    /** Every 3 m, from one corner to the next. */
    private fun line(vararg corners: Pair<Double, Double>, noise: Double = 0.0, seed: Int = 1): List<GeoPoint> {
        val random = Random(seed)
        fun jitter() = if (noise == 0.0) 0.0 else random.nextDouble(-noise, noise)
        return corners.toList().zipWithNext { (x0, y0), (x1, y1) ->
            val steps = maxOf(1, (kotlin.math.hypot(x1 - x0, y1 - y0) / 3).toInt())
            (0 until steps).map { i ->
                val t = i.toDouble() / steps
                point(x0 + t * (x1 - x0) + jitter(), y0 + t * (y1 - y0) + jitter())
            }
        }.flatten() + corners.last().let { (x, y) -> point(x, y) }
    }

    @Test
    fun crossingAtTheLight_findsIt_inTheMiddleOfTheRoad() {
        val run = line(-200.0 to -11.0, 0.0 to -11.0, 0.0 to 11.0, 0.0 to 200.0)
        val stops = lightsAlong(run, listOf(light))
        assertEquals(1, stops.size)
        assertEquals("osm:way/1", stops[0].lightId)
        assertEquals(211.0, stops[0].metres, 4.0)
    }

    @Test
    fun walkingPastOnThePavement_doesNotCount() {
        for (seed in 1..20) {
            val run = line(-200.0 to -11.0, 200.0 to -11.0, noise = 3.0, seed = seed)
            assertTrue("seed $seed", lightsAlong(run, listOf(light)).isEmpty())
        }
    }

    @Test
    fun crossingTheRoadFarFromTheLight_doesNotCount() {
        val run = line(-200.0 to -11.0, -40.0 to -11.0, -40.0 to 11.0, -200.0 to 11.0)
        assertTrue(lightsAlong(run, listOf(light)).isEmpty())
    }

    @Test
    fun aLoopThroughTheLightTwice_findsItTwice() {
        val run = line(
            -100.0 to -11.0, 0.0 to -11.0, 0.0 to 11.0, 0.0 to 150.0, 150.0 to 150.0, 150.0 to 11.0,
            0.0 to 11.0, 0.0 to -11.0, -100.0 to -11.0
        )
        val stops = lightsAlong(run, listOf(light))
        assertEquals(2, stops.size)
        assertTrue(stops[1].metres > stops[0].metres + 300)
    }

    @Test
    fun goingBackAndForthOverTheMiddle_isOneWait() {
        val run = line(0.0 to -40.0, 0.0 to 11.0, 0.0 to -11.0, 0.0 to 11.0, 0.0 to 40.0)
        assertEquals(1, lightsAlong(run, listOf(light)).size)
    }

    @Test
    fun theLightsComeInTheOrderOfTheRun() {
        val second = LightLine("osm:way/2", point(100.0, -8.0), point(100.0, 8.0))
        val run = line(100.0 to -40.0, 100.0 to 11.0, 0.0 to 11.0, 0.0 to -40.0)
        assertEquals(listOf("osm:way/2", "osm:way/1"), lightsAlong(run, listOf(light, second)).map { it.lightId })
    }

    @Test
    fun aFixedRoute_waitsAtItsLights() {
        val run = line(0.0 to -100.0, 0.0 to 100.0)
        val route = fixedRoute(run, lightsAlong(run, listOf(light)))
        val timed = timed(route, departureMs = 0, speed = 3.0, waits = { _, _ -> 30.0 })
        assertEquals(200.0, timed.metres, 1.0)
        assertEquals(200.0 / 3 + 30, timed.seconds, 1.0)
        assertEquals(30.0, timed.waitSeconds, 0.01)
        assertTrue(timed.lights.single().known)
    }
}
