package com.mobilecomputing.manual_data_logger.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TwistGateTest {
    @Test
    fun aSmallTwistWhileZooming_doesNotTurnTheMap() {
        val gate = TwistGate()
        repeat(5) { assertNull(gate.onTwist(2f)) }
        repeat(5) { assertNull(gate.onTwist(-2f)) }
    }

    @Test
    fun past15Degrees_theMapStartsFromWhereItIs_thenFollowsTheFingers() {
        val gate = TwistGate()
        repeat(3) { assertNull(gate.onTwist(-4f)) }
        assertEquals(0f, gate.onTwist(-4f)!!, 0f)
        assertEquals(3f, gate.onTwist(3f)!!, 0f)
    }

    @Test
    fun aNewGesture_startsFromZero() {
        val gate = TwistGate()
        gate.onTwist(20f)
        gate.reset()
        assertNull(gate.onTwist(5f))
    }
}
