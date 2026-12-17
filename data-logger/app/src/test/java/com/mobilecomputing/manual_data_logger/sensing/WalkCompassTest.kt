package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.geo.angleBetween
import com.mobilecomputing.manual_data_logger.geo.normalizeDegrees
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.cos
import kotlin.math.sin

class WalkCompassTest {
    private val random = Random(1)
    private val compass = WalkCompass()
    private var now = 1_000_000L
    private var walkingSince = now
    private var north: (Double) -> Double = { it } // what the compass makes of the phone's true direction
    private var gyroOrigin: Double? = 123.0
    private var heldToRead = true

    /**
     * Walks [towards] for a while, with the phone turned by [angle] from there.
     *
     * @param course what GPS says, or null without GPS
     */
    private fun walk(seconds: Int, towards: Double, angle: Double, course: Double? = towards) = repeat(seconds) {
        now += 1_000
        val phone = towards - angle + random.nextGaussian() * 8
        val gyro = gyroOrigin?.let { normalizeDegrees(phone + it).toFloat() }
        compass.onYaw(now, normalizeDegrees(north(phone)).toFloat(), gyro, heldToRead)
        if (course != null) {
            compass.onFix(Fix(now, 36.0, 129.3, 3f, speed = 1.3f, course = normalizeDegrees(course).toFloat()))
        }
        compass.learn(now, Motion.WALKING, walkingSince)
    }

    private fun assertDirection(expected: Double, heading: Heading?) =
        assertTrue("$heading, not $expected", heading != null && angleBetween(expected, heading.degrees) < 12)

    private fun lately() = compass.direction(now - 6_000, now)

    @Test
    fun inAPocket_learnsTheAngleOnAStraightWalk_andGivesTheDirectionAfterATurn() {
        for (origin in listOf(123.0, null)) for (angle in listOf(0.0, 95.0, 200.0, 340.0)) {
            gyroOrigin = origin
            compass.onMoved(now, inHand = false)
            walk(60, towards = 350.0, angle = angle)
            walk(8, towards = 80.0, angle = angle, course = 350.0) // GPS has not turned yet
            assertDirection(80.0, lately())
            walk(40, towards = 80.0, angle = angle)
        }
    }

    @Test
    fun inTheHand_thePhonePointsAhead_onceTheGyroscopeConfirmsTheCompass() {
        compass.onMoved(now, inHand = true)
        walk(20, towards = 0.0, angle = 10.0, course = null)
        assertNull("the compass could be wrong", lately())
        walk(8, towards = 270.0, angle = -5.0, course = null)
        assertDirection(270.0, lately())
        assertTrue("nothing more to learn", compass.isSure(now - 6_000, now))
    }

    @Test
    fun inTheHand_withoutGyroscope_theCompassIsNotBelieved() {
        gyroOrigin = null
        compass.onMoved(now, inHand = true)
        walk(60, towards = 0.0, angle = 0.0)
        walk(8, towards = 270.0, angle = 0.0)
        assertNull(lately())
    }

    @Test
    fun inTheHand_heldSideways_saysNothing() {
        heldToRead = false
        compass.onMoved(now, inHand = true)
        walk(20, towards = 0.0, angle = 90.0, course = null)
        walk(8, towards = 270.0, angle = 90.0, course = null)
        assertNull(lately())
    }

    /** As on a real walk: it showed west all the way around a crossroads. */
    @Test
    fun stuckCompass_isFoundOut_andTheGyroscopeTakesOver() {
        north = { 270.0 }
        for (inHand in listOf(true, false)) {
            compass.onMoved(now, inHand)
            walk(20, towards = 0.0, angle = 0.0, course = null)
            walk(8, towards = 90.0, angle = 0.0, course = null)
            assertNull(lately())
            walk(60, towards = 90.0, angle = 0.0)
            walk(8, towards = 180.0, angle = 0.0, course = null)
            assertDirection(180.0, lately())
        }
    }

    @Test
    fun gyroscopeStartingOver_isNotMistakenForATurn() {
        walk(60, towards = 0.0, angle = 50.0)
        now += 20_000 // the sensors were off
        gyroOrigin = 300.0
        walk(8, towards = 90.0, angle = 50.0, course = null)
        assertDirection(90.0, lately()) // from the compass, whose angle still holds
    }

    @Test
    fun straySwings_doNotSpoilTheDirection() {
        walk(60, towards = 0.0, angle = 50.0)
        walk(3, towards = 0.0, angle = 50.0)
        compass.onYaw(now, 130f, 250f) // tipped over
        walk(4, towards = 0.0, angle = 50.0)
        assertDirection(0.0, lately())
    }

    @Test
    fun turning_isMeasuredWithoutHavingLearnedAnything() {
        for (turn in listOf(0.0, 60.0, 130.0, 180.0)) {
            compass.onMoved(now, inHand = false)
            walk(10, towards = 200.0, angle = 70.0, course = null)
            val setOff = now
            walk(10, towards = 200 + turn, angle = 70.0, course = null)
            val turned = compass.turned(setOff - 8_000..setOff - 1_000, setOff + 1_000..setOff + 8_000)
            assertEquals(turn, turned!!, 10.0)
        }
        val setOff = now
        compass.onMoved(now, inHand = true)
        walk(10, towards = 0.0, angle = 0.0, course = null)
        assertNull("moved in between", compass.turned(setOff - 8_000..setOff - 1_000, setOff + 1_000..setOff + 8_000))
    }

    @Test
    fun isSurerTheMoreItHasSeen() {
        walk(35, towards = 10.0, angle = 50.0)
        val early = lately()!!.sigma
        walk(60, towards = 10.0, angle = 50.0)
        assertTrue(lately()!!.sigma < early)
    }

    @Test
    fun rightAfterATurn_gpsTeachesNothing() {
        walk(20, towards = 10.0, angle = 50.0)
        assertNull("too short", lately())
        repeat(6) { walk(20, towards = 80.0 + 70 * it, angle = 50.0) }
        assertEquals("never straight for long", 0, compass.learned)
    }

    @Test
    fun movingThePhone_forgetsItsAngle_butNotWhereItPointedBefore() {
        walk(60, towards = 10.0, angle = 50.0)
        val moved = now
        compass.onMoved(now, inHand = false)
        walk(8, towards = 10.0, angle = 140.0)
        assertNull(lately())
        assertDirection(10.0, compass.direction(moved - 6_000, moved))
    }

    @Test
    fun contradictoryGps_isNotTrusted() {
        walk(55, towards = 0.0, angle = 50.0)
        walk(35, towards = 0.0, angle = 50.0, course = 120.0)
        assertNull(lately())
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
    fun heldToRead_isUprightAndNotSideways() {
        for ((tilt, roll) in listOf(0.0 to 0.0, 40.0 to 0.0, 30.0 to 20.0)) {
            assertTrue("tilt $tilt roll $roll", isHeldToRead(rotation(70.0, tilt, roll)))
        }
        // In a pocket, hanging by one's side, and turned to watch a video
        for ((tilt, roll) in listOf(85.0 to 0.0, -60.0 to 0.0, 0.0 to 60.0, 10.0 to -80.0)) {
            assertFalse("tilt $tilt roll $roll", isHeldToRead(rotation(70.0, tilt, roll)))
        }
    }

    @Test
    fun phoneDirection_holdsWhileALegSwings() {
        for (tilt in 60..120 step 5) {
            assertEquals(20.0, phoneDirection(rotation(20.0, tilt.toDouble(), 0.0)).bearing, 0.01)
        }
    }
}
