package com.mobilecomputing.manual_data_logger.routing

import org.junit.Assert.assertEquals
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

    @Test
    fun best_leavesNowWhenWaitingSavesTooLittle() {
        val green = { departureMs: Long -> Route(emptyList(), emptyList(), 2_000.0, 600.0, emptyList()) }
        assertEquals(0L, Departure.best(0, green) { it }!!.first)
    }
}
