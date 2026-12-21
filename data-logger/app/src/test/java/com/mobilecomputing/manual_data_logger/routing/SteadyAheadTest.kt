package com.mobilecomputing.manual_data_logger.routing

import org.junit.Assert.assertEquals
import org.junit.Test

class SteadyAheadTest {
    private fun light(id: String, metres: Double, wait: Double) = LightStop(id, 0, metres, wait, known = true)
    private val route = Route(emptyList(), emptyList(), 1000.0, 600.0, listOf(light("a", 300.0, 0.0), light("b", 700.0, 0.0)))

    private fun ahead(left: Double, seconds: Double, vararg lights: LightStop) = Ahead(left, seconds, lights.toList())

    @Test
    fun theWaits_areOnlyTakenAgainEveryFewSeconds() {
        val steady = SteadyAhead()
        val first = steady.update(0, 0, route, 0.0, ahead(1000.0, 400.0, light("a", 300.0, 20.0), light("b", 700.0, 0.0)))
        assertEquals(400_000L, first.arrivalMs)

        // GPS jumped: the waits worked out now are different, but what is shown stays.
        val jumped = steady.update(2_000, 2_000, route, 10.0, ahead(990.0, 480.0, light("a", 300.0, 2.0), light("b", 700.0, 90.0)))
        assertEquals(listOf(20.0, 0.0), jumped.ahead.lights.map { it.waitSeconds })
        assertEquals("the distance is the latest", 990.0, jumped.ahead.metres, 0.0)
        assertEquals("the arrival stays, so the time left counts down", 398.0, jumped.ahead.seconds, 0.01)
        assertEquals(400_000L, jumped.arrivalMs)

        val later = steady.update(RoutingConfig.SHOWN_WAITS_MS, RoutingConfig.SHOWN_WAITS_MS, route, 15.0,
            ahead(985.0, 480.0, light("a", 300.0, 2.0), light("b", 700.0, 90.0)))
        assertEquals(listOf(2.0, 90.0), later.ahead.lights.map { it.waitSeconds })
        assertEquals(RoutingConfig.SHOWN_WAITS_MS + 480_000, later.arrivalMs)
    }

    @Test
    fun passingALight_orANewRoute_showsTheWaitsAtOnce() {
        val steady = SteadyAhead()
        steady.update(0, 0, route, 0.0, ahead(1000.0, 400.0, light("a", 300.0, 20.0), light("b", 700.0, 0.0)))
        val passed = steady.update(1_000, 1_000, route, 310.0, ahead(690.0, 250.0, light("b", 700.0, 30.0)))
        assertEquals(listOf(30.0), passed.ahead.lights.map { it.waitSeconds })

        val replanned = Route(emptyList(), emptyList(), 700.0, 300.0, route.lights)
        val other = steady.update(2_000, 2_000, replanned, 0.0, ahead(700.0, 260.0, light("b", 400.0, 45.0)))
        assertEquals(listOf(45.0), other.ahead.lights.map { it.waitSeconds })
    }

    @Test
    fun atTheLight_itsWaitCountsDownEachSecond() {
        val steady = SteadyAhead()
        steady.update(0, 0, route, 280.0, ahead(720.0, 300.0, light("a", 300.0, 40.0), light("b", 700.0, 0.0)))
        val waiting = steady.update(1_000, 1_000, route, 285.0, ahead(715.0, 300.0, light("a", 300.0, 39.0), light("b", 700.0, 70.0)))
        assertEquals("the light the runner is at", 39.0, waiting.ahead.lights[0].waitSeconds, 0.0)
        assertEquals("the others stay", 0.0, waiting.ahead.lights[1].waitSeconds, 0.0)
    }

    @Test
    fun beforeLeaving_theArrivalCountsFromTheDeparture() {
        val steady = SteadyAhead()
        val shown = steady.update(0, 20_000, route, 0.0, ahead(1000.0, 400.0))
        assertEquals(420_000L, shown.arrivalMs)
        assertEquals(400.0, shown.ahead.seconds, 0.0)
        val counting = steady.update(3_000, 20_000, route, 0.0, ahead(1000.0, 400.0))
        assertEquals("the countdown to leave included", 417.0, counting.ahead.seconds, 0.01)
    }

    @Test
    fun afterAReset_whatIsShownIsTheLatest() {
        val steady = SteadyAhead()
        steady.update(0, 0, route, 0.0, ahead(1000.0, 400.0, light("a", 300.0, 20.0)))
        steady.reset()
        val resumed = steady.update(1_000, 1_000, route, 0.0, ahead(1000.0, 450.0, light("a", 300.0, 70.0)))
        assertEquals(70.0, resumed.ahead.lights.single().waitSeconds, 0.0)
    }
}
