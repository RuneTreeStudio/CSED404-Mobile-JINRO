package com.mobilecomputing.manual_data_logger.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StartupMeterTest {
    /** Waits 20 s at a light that turns green at 20 s, and sets off [delay] seconds later. */
    private fun StartupMeter.stop(atMs: Long, delay: Double, greenKnown: Boolean = true): Long {
        val green = atMs + 20_000
        var ms = atMs
        while (ms < green + delay * 1000) { onFix(ms, 0.2, green.takeIf { greenKnown }); ms += 1_000 }
        onFix((green + delay * 1000).toLong(), 1.5, null)
        return ms + 60_000
    }

    @Test
    fun startup_isTheTypicalOneAtFirst() {
        val meter = StartupMeter()
        meter.stop(0, 4.0)
        assertEquals(RoutingConfig.STARTUP_S, meter.seconds, 0.0)
    }

    @Test
    fun startup_followsTheRunnersDepartures() {
        val meter = StartupMeter()
        var ms = 0L
        for (delay in listOf(3.0, 4.0, 5.0, 30.0)) ms = meter.stop(ms, delay) // 30 s: not waiting for this green
        assertEquals(4.0, meter.seconds, 0.0)
    }

    @Test
    fun startup_ignoresStopsWithoutAKnownGreen() {
        val meter = StartupMeter()
        var ms = 0L
        repeat(5) { ms = meter.stop(ms, 6.0, greenKnown = false) }
        assertEquals(RoutingConfig.STARTUP_S, meter.seconds, 0.0)
    }

    @Test
    fun withStartup_addsItAfterAStopOnly() {
        val waits = WithStartup({ id, _ -> mapOf("red" to 20.0, "green" to 0.0)[id] }, 2.0)
        assertEquals(22.0, waits.secondsAt("red", 0)!!, 0.0)
        assertEquals(0.0, waits.secondsAt("green", 0)!!, 0.0)
        assertNull(waits.secondsAt("unknown", 0))
    }
}
