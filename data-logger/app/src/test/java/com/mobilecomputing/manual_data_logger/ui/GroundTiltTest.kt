package com.mobilecomputing.manual_data_logger.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundTiltTest {
    private val width = 1080
    private val height = 2000
    private val tilt = GroundTilt(45.0, width / 2.0, 1500.0, GroundTilt.cameraDistanceFor(height))

    @Test
    fun thePivot_staysWhereItIs() {
        val pivot = tilt.toScreen(540f, 1500f)
        assertEquals(540f, pivot.x, 0.01f)
        assertEquals(1500f, pivot.y, 0.01f)
        assertEquals(1f, pivot.scale, 0.001f)
    }

    @Test
    fun theGroundAhead_goesAwayAndGetsSmaller() {
        val ahead = tilt.toScreen(540f, 1000f) // 500 px up the flat map
        assertTrue("still above the pivot", ahead.y < 1500f)
        assertTrue("but less than 500 px above it", ahead.y > 1000f)
        assertTrue(ahead.scale < 1f)
        val behind = tilt.toScreen(540f, 1800f)
        assertTrue("closer, under the runner", behind.scale > 1f)
        // A street across the way ahead looks shorter than the same street at the pivot.
        val left = tilt.toScreen(440f, 1000f)
        val right = tilt.toScreen(640f, 1000f)
        assertTrue(right.x - left.x < 200f)
    }

    @Test
    fun theInverse_findsTheGroundBack() {
        for ((x, y) in listOf(0f to 0f, 1080f to 300f, 200f to 1999f, 540f to 900f)) {
            val ground = tilt.toGround(x, y)
            val back = tilt.toScreen(ground.x, ground.y)
            assertEquals(x, back.x, 0.5f)
            assertEquals(y, back.y, 0.5f)
        }
    }

    @Test
    fun theGroundShown_isWiderAndTallerThanTheScreen() {
        val (left, top, right, bottom) = tilt.groundBounds(width, height).toList()
        assertTrue("far ahead", top < -height)
        assertTrue("wider at the top", left < 0 && right > width)
        assertEquals("as wide on both sides", width - right, left, 1f)
        assertTrue(bottom >= height)
        assertTrue("the horizon is above the screen", tilt.horizonY < 0)
    }

    @Test
    fun flat_changesNothing() {
        val flat = GroundTilt(0.0, 540.0, 1500.0, GroundTilt.cameraDistanceFor(height))
        val point = flat.toScreen(123f, 456f)
        assertEquals(123f, point.x, 0.001f)
        assertEquals(456f, point.y, 0.001f)
        assertEquals(1f, point.scale, 0.001f)
        assertEquals(listOf(0f, 0f, width.toFloat(), height.toFloat()), flat.groundBounds(width, height).toList())
    }
}
