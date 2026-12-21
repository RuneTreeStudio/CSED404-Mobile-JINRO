package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.Vec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LineTest {
    private val origin = GeoPoint(36.03, 129.36)

    /** Metres east and north of [origin]. */
    private fun point(x: Double, y: Double) = origin.moved(Vec(x, y))

    private fun assertAt(x: Double, y: Double, actual: GeoPoint) {
        val at = offset(origin, actual)
        assertEquals("east", x, at.x, 0.01)
        assertEquals("north", y, at.y, 0.01)
    }

    @Test
    fun aStraightLine_movesToItsRight() {
        val moved = listOf(point(0.0, 0.0), point(100.0, 0.0)).offsetBy(5.0)
        assertAt(0.0, -5.0, moved[0])
        assertAt(100.0, -5.0, moved[1])
    }

    @Test
    fun aNegativeOffset_movesToItsLeft() {
        val moved = listOf(point(0.0, 0.0), point(100.0, 0.0)).offsetBy(-5.0)
        assertAt(0.0, 5.0, moved[0])
    }

    @Test
    fun atARightAngle_theCornerIsMitred() {
        // East, then north: the right side is on the outside of the bend.
        val moved = listOf(point(0.0, 0.0), point(100.0, 0.0), point(100.0, 100.0)).offsetBy(5.0)
        assertEquals(3, moved.size)
        assertAt(105.0, -5.0, moved[1])
        assertAt(105.0, 100.0, moved[2])
    }

    @Test
    fun atASharpTurn_theCornerIsCutOff() {
        // East, then almost straight back: a mitre would reach far beyond the bend.
        val moved = listOf(point(0.0, 0.0), point(100.0, 0.0), point(0.0, 10.0)).offsetBy(5.0)
        assertEquals(4, moved.size)
        assertAt(100.0, -5.0, moved[1])
        assertEquals(5.0, metresBetween(moved[2], point(100.0, 0.0)), 0.01)
    }

    @Test
    fun repeatedPoints_areIgnored() {
        val moved = listOf(point(0.0, 0.0), point(0.0, 0.0), point(100.0, 0.0)).offsetBy(5.0)
        assertEquals(2, moved.size)
        assertAt(0.0, -5.0, moved[0])
    }

    @Test
    fun theBearingAhead_looksPastTheNextBend() {
        val line = listOf(point(0.0, 0.0), point(0.0, 100.0), point(100.0, 100.0)) // north, then east
        assertEquals(0.0, line.bearingAhead(20.0, 40.0)!!, 0.1)
        assertEquals("the corner ahead already counts", 45.0, line.bearingAhead(80.0, 40.0)!!, 0.5)
        assertEquals(90.0, line.bearingAhead(150.0, 40.0)!!, 0.1)
        assertEquals("at the end", null, line.bearingAhead(200.0, 40.0))
    }

    @Test
    fun noOffset_keepsTheLine() {
        val line = listOf(point(0.0, 0.0), point(100.0, 0.0))
        assertSame(line, line.offsetBy(0.0))
    }
}
