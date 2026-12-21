package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingGeometry
import com.mobilecomputing.manual_data_logger.data.db.RunRoute
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.geo.destination
import com.mobilecomputing.manual_data_logger.routing.GeoPoint
import com.mobilecomputing.manual_data_logger.routing.LineCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A line 200 m north, across a road at 100 m whose crossing has a light, and past another light it does not cross. */
class SavedRouteLightsTest {
    private fun point(x: Double, y: Double) =
        GeoPoint(destination(36.03, 129.36, 0.0, y).first, destination(36.03, 129.36, 90.0, x).second)

    private val line = (0..100).map { point(0.0, it * 2.0) }
    private val crossings = listOf(crossing("crossed", 0.0, 100.0), crossing("beside", 40.0, 100.0))

    private fun crossing(id: String, x: Double, y: Double): Crossing {
        val a = point(x, y - 8)
        val b = point(x, y + 8)
        return Crossing(id, a.lat, a.lon, b.lat, b.lon, SignalStatus.CONFIRMED, CrossingGeometry.MAPPED)
    }

    private val recorded = RunRoute(name = "Run", createdAt = 0, metres = 200.0, durationMs = 0, line = LineCodec.encode(line))

    @Test
    fun aRecordedRun_findsItsLightsFromItsLine() {
        assertFalse(recorded.planned)
        assertEquals(listOf("crossed"), recorded.lightsOn(line, crossings).map { it.lightId })
    }

    @Test
    fun aPlannedRoute_keepsTheLightsOfItsPlan() {
        val planned = recorded.copy(lights = "96.0 beside")
        assertTrue(planned.planned)
        val lights = planned.lightsOn(line, crossings)
        assertEquals(listOf("beside"), lights.map { it.lightId })
        assertEquals(96.0, lights.single().metres, 0.01)
    }
}
