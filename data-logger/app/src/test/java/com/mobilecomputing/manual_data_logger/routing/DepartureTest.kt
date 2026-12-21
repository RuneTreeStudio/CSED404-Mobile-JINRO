package com.mobilecomputing.manual_data_logger.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DepartureTest {
    /** A run of 600 s with one light, red from 100 s to 160 s after a departure at 0. */
    private fun route(departureMs: Long): Route {
        val arrival = 100.0 + departureMs / 1000.0
        val wait = if (arrival < 160) 160 - arrival else 0.0
        return Route(emptyList(), emptyList(), 2_000.0, 600.0 + wait, listOf(LightStop("light", 0, 300.0, wait, true)))
    }

    @Test
    fun best_waitsAtTheStartToMissTheRed() {
        val (departureMs, _) = Departure.best(0, ::route) { it }!!
        assertEquals(60_000L, departureMs) // 60 s at the start, rather than 60 s at the light that count double
    }

    /** A light of a 150 s cycle, red for its first 130 s, met 10 s into it when leaving now: green only after 120 s. */
    private fun longRed(departureMs: Long): Route {
        val inCycle = (10.0 + departureMs / 1000.0) % 150
        val wait = if (inCycle < 130) 130 - inCycle else 0.0
        return Route(emptyList(), emptyList(), 2_000.0, 600.0 + wait, listOf(LightStop("light", 0, 300.0, wait, true)))
    }

    @Test
    fun best_looksAsFarAsTheCycleOfTheLights() {
        val (_, overCycle) = Departure.best(0, ::longRed, { 150.0 }) { it }!!
        assertEquals("over a whole cycle, the green is found", 0.0, overCycle.waitSeconds, 0.0)
        val (_, overMinute) = Departure.best(0, ::longRed) { it }!!
        assertTrue("within a minute, the red is met anyway", overMinute.waitSeconds > 0)
    }

    @Test
    fun within_findsTheGreensOfTheWindow_soonestFirst() {
        // Green 130 to 150 s into each cycle: leaving 120 to 135 s after the start of the window, then every 150 s.
        val slots = Departure.within(0, 600_000, ::longRed, { _, ms -> longRed(ms) }) { it }
        assertEquals(3, slots.size)
        assertTrue(slots.all { it.second.waitSeconds == 0.0 })
        assertEquals(listOf(120_000L, 270_000L, 420_000L), slots.map { it.first })
    }

    @Test
    fun within_offersTheLeastWaitWhenEveryTimeMeetsARed() {
        val slots = Departure.within(0, 60_000, ::longRed, { _, ms -> longRed(ms) }) { it }
        assertEquals(60_000L, slots.first().first) // 60 s later, 60 s less at the light
    }

    @Test
    fun best_leavesNowWhenWaitingSavesTooLittle() {
        val green = { departureMs: Long -> Route(emptyList(), emptyList(), 2_000.0, 600.0, emptyList()) }
        assertEquals(0L, Departure.best(0, green) { it }!!.first)
    }
}
