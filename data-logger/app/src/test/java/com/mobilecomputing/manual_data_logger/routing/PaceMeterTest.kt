package com.mobilecomputing.manual_data_logger.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceMeterTest {
    @Test
    fun pace_leavesTheStopsAtLightsOut() {
        val meter = PaceMeter()
        var ms = 0L
        repeat(30) { meter.onFix(ms, 2.8); ms += 1_000 }
        repeat(40) { meter.onFix(ms, 0.1); ms += 1_000 } // waiting at a red light
        repeat(10) { meter.onFix(ms, 2.8); ms += 1_000 }
        assertEquals(2.8, meter.speed!!, 1e-9)
    }

    @Test
    fun pace_isNotPulledByAJumpOfGps() {
        val meter = PaceMeter()
        (0 until 20).forEach { meter.onFix(it * 1_000L, if (it == 10) 6.5 else 3.0) }
        assertEquals(3.0, meter.speed!!, 1e-9)
    }

    @Test
    fun pace_followsTheLastTwoMinutes() {
        val meter = PaceMeter()
        repeat(120) { meter.onFix(it * 1_000L, 3.0) }
        repeat(120) { meter.onFix(120_000L + it * 1_000L, 2.5) }
        assertEquals(2.5, meter.speed!!, 1e-9)
    }

    @Test
    fun pace_isUnknownAtFirst() {
        val meter = PaceMeter()
        repeat(RoutingConfig.MIN_PACE_FIXES - 1) { meter.onFix(it * 1_000L, 3.0) }
        assertNull(meter.speed)
    }

    @Test
    fun differs_beyondTenPercent() {
        val planned = 1000.0 / 360 // 6:00 /km
        assertFalse(PaceMeter.differs(1000.0 / 380, planned)) // 6:20
        assertTrue(PaceMeter.differs(1000.0 / 405, planned)) // 6:45
        assertTrue(PaceMeter.differs(1000.0 / 320, planned)) // 5:20
    }
}
