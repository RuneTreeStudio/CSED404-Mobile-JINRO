package com.mobilecomputing.manual_data_logger.sensing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

class GaitTest {
    private val random = Random(1)
    private val gait = Gait()
    private var now = 5_000_000L

    private fun feed(seconds: Double, everyMs: Long = 10, shake: (Double) -> Double) {
        val end = now + (seconds * 1000).toLong()
        while (now < end) {
            now += everyMs
            gait.onSample(now, (9.81 + shake(now / 1000.0) + random.nextGaussian() * 0.1).toFloat())
        }
    }

    private val still = { _: Double -> 0.0 }
    private val steps = { t: Double -> 3 * sin(2 * PI * 1.8 * t) + 1.5 * sin(2 * PI * 0.9 * t) }

    @Test
    fun steps_areToldFromHandlingByTheirRhythm() {
        feed(5.0, shake = still)
        assertEquals(Shaking.NONE, gait.state(now))
        feed(4.0, shake = steps)
        assertEquals(Shaking.STEPS, gait.state(now))
        feed(4.0) { 3 * random.nextGaussian() }
        assertEquals(Shaking.OTHER, gait.state(now))
    }

    @Test
    fun setOff_isDatedToWhenItHappened() {
        feed(6.0, shake = still)
        val setOff = now
        feed(4.0, shake = steps)
        assertEquals(setOff.toDouble(), gait.since(moving = true).toDouble(), 300.0)
        val stopped = now
        feed(3.0, shake = still)
        assertEquals(stopped.toDouble(), gait.since(moving = false).toDouble(), 300.0)
    }

    @Test
    fun slowSensors_workToo() {
        feed(5.0, everyMs = 55, shake = steps)
        assertEquals(Shaking.STEPS, gait.state(now))
    }

    @Test
    fun withoutRecentSamples_saysNothing() {
        assertNull(gait.state(now))
        feed(1.0, shake = steps)
        assertNull("too short to show a rhythm", gait.state(now))
        feed(4.0, shake = steps)
        assertNull("sensor off", gait.state(now + 5_000))
        now += 60_000
        feed(1.0, shake = steps)
        assertNull("what came before the break does not count", gait.state(now))
    }
}
