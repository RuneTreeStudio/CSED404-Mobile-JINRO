package com.mobilecomputing.manual_data_logger.sensing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.cos
import kotlin.math.sin

class PocketCompassTest {
    private val random = Random(1)
    private val compass = PocketCompass()
    private var now = 1_000_000L
    private var walkingSince = now

    /** Walks [towards] for a while, with the phone turned by [angle] in the pocket. */
    private fun walk(seconds: Int, towards: Double, angle: Double, course: Double = towards) = repeat(seconds) {
        now += 1_000
        compass.onYaw(now, normalizeDegrees(towards - angle + random.nextGaussian() * 10).toFloat())
        compass.onFix(Fix(now, 36.0, 129.3, 3f, speed = 1.3f, course = normalizeDegrees(course).toFloat()))
        compass.learn(now, Motion.WALKING, walkingSince)
    }

    private fun assertDirection(expected: Double, heading: Heading?) =
        assertTrue("$heading, not $expected", heading != null && angleBetween(expected, heading.degrees) < 12)

    @Test
    fun learnsTheAngleOnAStraightWalk_andGivesTheDirectionAfterATurn() {
        for (angle in listOf(0.0, 95.0, 200.0, 340.0)) {
            compass.reset()
            walkingSince = now
            walk(60, towards = 350.0, angle = angle)
            val turned = now
            walk(8, towards = 80.0, angle = angle, course = 350.0) // GPS has not turned yet
            assertDirection(80.0, compass.direction(turned, now))
            walk(40, towards = 80.0, angle = angle)
        }
    }

    @Test
    fun straySwings_doNotSpoilTheDirection() {
        walk(60, towards = 0.0, angle = 50.0)
        val from = now
        walk(3, towards = 0.0, angle = 50.0)
        compass.onYaw(now, 130f) // tipped over
        walk(4, towards = 0.0, angle = 50.0)
        assertDirection(0.0, compass.direction(from, now))
    }

    @Test
    fun turningBack_isNoticedWithoutHavingLearnedAnything() {
        for ((turn, back) in listOf(0.0 to false, 60.0 to false, 130.0 to true, 180.0 to true)) {
            compass.reset()
            repeat(10) { compass.onYaw(now + it * 1_000, 200f) }
            val setOff = now + 10_000
            repeat(10) { compass.onYaw(setOff + it * 1_000, normalizeDegrees(200 + turn).toFloat()) }
            assertEquals("turned by $turn", back, compass.turnedBack(setOff))
            now = setOff + 20_000
        }
        compass.reset()
        assertEquals("unknown", false, compass.turnedBack(now))
    }

    @Test
    fun isSurerTheMoreItHasSeen() {
        walk(25, towards = 10.0, angle = 50.0)
        val early = compass.direction(now - 5_000, now)!!.sigma
        walk(60, towards = 10.0, angle = 50.0)
        assertTrue(compass.direction(now - 5_000, now)!!.sigma < early)
    }

    @Test
    fun knowsNothingYet_rightAfterATurnOrOnceTakenOut() {
        walk(12, towards = 10.0, angle = 50.0)
        assertNull("too short", compass.direction(now - 5_000, now))
        repeat(6) { walk(12, towards = 80.0 + 70 * it, angle = 50.0) }
        assertEquals("never straight for long", 0, compass.learned)

        walk(40, towards = 10.0, angle = 50.0)
        assertTrue(compass.learned > 0)
        compass.reset()
        assertNull(compass.direction(now - 5_000, now))
    }

    @Test
    fun contradictoryGps_isNotTrusted() {
        walk(45, towards = 0.0, angle = 50.0)
        walk(35, towards = 0.0, angle = 50.0, course = 120.0)
        assertNull(compass.direction(now - 5_000, now))
    }

    /** The phone's axes for a heading, the top raised by [tilt], then leaned sideways by [roll]. */
    private fun rotation(heading: Double, tilt: Double, roll: Double): FloatArray {
        val (h, t, r) = listOf(heading, tilt, roll).map { Math.toRadians(it) }
        fun turned(x: Double, y: Double, z: Double): List<Double> {
            val (rx, rz) = Pair(x * cos(r) + z * sin(r), -x * sin(r) + z * cos(r))
            val (ty, tz) = Pair(y * cos(t) - rz * sin(t), y * sin(t) + rz * cos(t))
            return listOf(rx * cos(h) + ty * sin(h), -rx * sin(h) + ty * cos(h), tz)
        }
        val columns = listOf(turned(1.0, 0.0, 0.0), turned(0.0, 1.0, 0.0), turned(0.0, 0.0, 1.0))
        return FloatArray(9) { columns[it % 3][it / 3].toFloat() }
    }

    @Test
    fun phoneDirection_turnsWithTheUserInAnyPosition() {
        assertEquals("flat, it is the compass", 70.0, phoneDirection(rotation(70.0, 0.0, 0.0)).bearing, 0.01)
        for (tilt in listOf(0.0, 40.0, 75.0, 90.0, 110.0)) for (roll in listOf(-90.0, -20.0, 0.0, 30.0, 90.0)) {
            val before = phoneDirection(rotation(0.0, tilt, roll)).bearing
            for (turn in listOf(45.0, 90.0, 180.0, 300.0)) {
                val after = phoneDirection(rotation(turn, tilt, roll)).bearing
                assertEquals("tilt $tilt roll $roll", turn, normalizeDegrees(after - before), 0.01)
            }
        }
    }

    @Test
    fun phoneDirection_holdsWhileALegSwings() {
        for (tilt in 60..120 step 5) {
            assertEquals(20.0, phoneDirection(rotation(20.0, tilt.toDouble(), 0.0)).bearing, 0.01)
        }
    }
}
