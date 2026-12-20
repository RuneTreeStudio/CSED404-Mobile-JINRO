package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TrackRecorderTest {
    private fun point(x: Double, y: Double) =
        GeoPoint(destination(36.03, 129.36, 0.0, y).first, destination(36.03, 129.36, 90.0, x).second)

    private var seconds = 0L

    /** One position per second, at 3 m/s. */
    private fun TrackRecorder.run(from: Double, to: Double, accuracy: Double = 5.0) {
        val steps = (abs(to - from) / 3).toInt()
        for (i in 0..steps) onFix(1000 * seconds++, point(from + (to - from) * i / steps, 0.0), accuracy)
    }

    private fun abs(x: Double) = kotlin.math.abs(x)

    @Test
    fun aStraightRun_isMeasuredAsRun() {
        val track = TrackRecorder(0)
        track.run(0.0, 600.0)
        assertEquals(600.0, track.metres, 6.0)
        assertEquals(1, track.segments.size)
        assertEquals(seconds * 1000 - 1000, track.activeMs(seconds * 1000 - 1000))
    }

    @Test
    fun waitingAtALight_addsNoDistance() {
        val track = TrackRecorder(0)
        track.run(0.0, 300.0)
        val before = track.metres
        val random = Random(1)
        repeat(90) { // a long red, GPS wandering by a few metres
            track.onFix(1000 * seconds++, point(300 + random.nextDouble(-2.0, 2.0), random.nextDouble(-2.0, 2.0)), 6.0)
        }
        assertEquals(before, track.metres, 5.0)
    }

    @Test
    fun roughPositions_areLeftOut() {
        val track = TrackRecorder(0)
        track.run(0.0, 300.0)
        track.onFix(1000 * seconds++, point(300.0, 400.0), accuracy = 80.0)
        track.run(300.0, 600.0)
        assertEquals(600.0, track.metres, 6.0)
    }

    @Test
    fun aJumpOfGps_isLeftOut_butAMoveItKeepsShowingIsNot() {
        val track = TrackRecorder(0)
        track.run(0.0, 300.0)
        track.onFix(1000 * seconds++, point(300.0, 60.0), accuracy = 5.0) // 60 m in a second: a jump
        track.run(303.0, 600.0)
        assertEquals(600.0, track.metres, 6.0)

        // No position for a while, then the runner is far: after a few, it is believed.
        seconds += 5
        repeat(4) { track.onFix(1000 * seconds++, point(1200.0 + it * 3, 0.0), accuracy = 5.0) }
        assertEquals(1209.0, track.metres, 10.0)
    }

    @Test
    fun aPause_countsNeitherTheWayNorTheTime() {
        val track = TrackRecorder(0)
        track.run(0.0, 300.0)
        val pausedAt = 1000 * seconds
        track.pause(pausedAt)
        assertTrue(track.paused)
        track.run(300.0, 600.0) // walked home with the recording paused
        val resumedAt = 1000 * seconds
        track.resume(resumedAt)
        track.run(900.0, 1200.0)
        assertEquals(600.0, track.metres, 10.0)
        assertEquals(2, track.segments.size)
        assertEquals(pausedAt + (1000 * seconds - resumedAt), track.activeMs(1000 * seconds))
        assertFalse(track.state().paused)
        assertTrue(track.state(finished = true).finished)
    }
}
