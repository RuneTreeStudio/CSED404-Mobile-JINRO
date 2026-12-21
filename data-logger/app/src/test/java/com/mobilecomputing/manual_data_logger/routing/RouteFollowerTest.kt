package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteFollowerTest {
    private fun point(x: Double, y: Double) =
        GeoPoint(destination(36.03, 129.36, 0.0, y).first, destination(36.03, 129.36, 90.0, x).second)

    private fun route(vararg line: GeoPoint, lights: List<LightStop> = emptyList()) =
        Route(emptyList(), line.toList(), line.toList().metres(), 0.0, lights)

    private var seconds = 0L

    /** One position per second, at 3 m/s. */
    private fun RouteFollower.run(from: Pair<Double, Double>, to: Pair<Double, Double>) {
        val metres = metresBetween(point(from.first, from.second), point(to.first, to.second))
        val steps = (metres / 3).toInt()
        for (i in 0..steps) {
            val t = i.toDouble() / steps
            val x = from.first + t * (to.first - from.first)
            val y = from.second + t * (to.second - from.second)
            onPosition(1000 * seconds++, point(x, y), accuracy = 5.0)
        }
    }

    @Test
    fun outAndBackOnTheSameStreet_theProgressNeverGoesBack() {
        val follower = RouteFollower(route(point(0.0, 0.0), point(600.0, 0.0), point(0.0, 0.0)))
        follower.run(0.0 to 12.0, 300.0 to 12.0) // on the pavement, 12 m from the middle of the street
        assertEquals(300.0, follower.metres, 3.0)
        follower.run(300.0 to 12.0, 600.0 to 12.0)
        assertEquals(600.0, follower.metres, 3.0)
        follower.run(600.0 to 12.0, 200.0 to 12.0)
        assertEquals(1000.0, follower.metres, 5.0)
        assertFalse(follower.isOff)
        assertFalse(follower.hasArrived)
        follower.run(200.0 to 12.0, 5.0 to 12.0)
        assertTrue(follower.hasArrived)
    }

    @Test
    fun aLoopIsNotOver_asItStarts() {
        val square = listOf(0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0, 0.0 to 0.0)
        val follower = RouteFollower(route(*square.map { (x, y) -> point(x, y) }.toTypedArray()))
        follower.run(0.0 to 0.0, 60.0 to 0.0)
        assertFalse(follower.hasArrived)
        assertEquals(60.0, follower.metres, 3.0)
    }

    @Test
    fun leavingTheRoute_isNoticedAfterAWhile() {
        val follower = RouteFollower(route(point(0.0, 0.0), point(600.0, 0.0)))
        follower.run(0.0 to 0.0, 200.0 to 0.0)
        follower.run(200.0 to 0.0, 200.0 to 45.0)
        assertFalse("too early to be sure", follower.isOff)
        follower.run(200.0 to 45.0, 200.0 to 90.0)
        assertTrue(follower.isOff)
        assertEquals(200.0, follower.metres, 5.0)
    }

    @Test
    fun oneWrongPosition_isNotLeaving() {
        val follower = RouteFollower(route(point(0.0, 0.0), point(600.0, 0.0)))
        follower.run(0.0 to 0.0, 100.0 to 0.0)
        follower.onPosition(1000 * seconds++, point(100.0, 90.0), accuracy = 5.0)
        follower.run(106.0 to 0.0, 160.0 to 0.0)
        assertFalse(follower.isOff)
        assertEquals(160.0, follower.metres, 3.0)
    }

    @Test
    fun theWaitsAheadFollowTheRunner() {
        fun light(id: String, metres: Double) = LightStop(id, 0, metres, waitSeconds = 0.0, known = true)
        val lights = listOf(light("near", 300.0), light("far", 600.0))
        val follower = RouteFollower(route(point(0.0, 0.0), point(900.0, 0.0), lights = lights))
        val waits = LightWaits { id, ms -> if (id == "near") (120 - ms / 1000.0).coerceAtLeast(0.0) else null }

        val atStart = follower.ahead(0, 3.0, waits)
        assertEquals(20.0, atStart.lights[0].waitSeconds, 0.5)
        assertEquals(300.0 + 20 + RoutingConfig.UNKNOWN_WAIT_S, atStart.seconds, 1.0)

        follower.run(0.0 to 0.0, 330.0 to 0.0)
        val after = follower.ahead(150_000, 3.0, waits)
        assertEquals(listOf("far"), after.lights.map { it.lightId })
        assertFalse(after.lights.single().known)
        assertEquals(570.0, after.metres, 3.0)
    }

    @Test
    fun afterAPause_theRestOfTheRoute_isTimedFromWhereTheRunnerIs() {
        fun light(id: String, metres: Double) = LightStop(id, 0, metres, waitSeconds = 0.0, known = true)
        val lights = listOf(light("passed", 100.0), light("next", 600.0))
        val follower = RouteFollower(route(point(0.0, 0.0), point(900.0, 0.0), lights = lights))
        follower.run(0.0 to 0.0, 300.0 to 0.0)
        // Green until 100 s after leaving, then 60 s of red.
        val waits = LightWaits { _, ms -> if (ms <= 100_000) 0.0 else (160 - ms / 1000.0).coerceAtLeast(0.0) }

        val now = follower.rest(0, 3.0, waits)
        assertEquals(600.0, now.metres, 3.0)
        assertEquals(listOf("next"), now.lights.map { it.lightId })
        assertEquals(0.0, now.waitSeconds, 0.0)
        val late = follower.rest(30_000, 3.0, waits)
        assertEquals("100 s to the light, after the green", 30.0, late.waitSeconds, 1.0)
        assertEquals(0L, Departure.best(0, { follower.rest(it, 3.0, waits) }, { it })!!.first)

        // Red until 120 s from now: setting off 20 s later saves the wait at the light.
        val red = LightWaits { _, ms -> (120 - ms / 1000.0).coerceAtLeast(0.0) }
        assertEquals(20_000L, Departure.best(0, { follower.rest(it, 3.0, red) }, { it })!!.first)
    }
}
