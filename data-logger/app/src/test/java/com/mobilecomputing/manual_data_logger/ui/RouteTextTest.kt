package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.routing.LightStop
import com.mobilecomputing.manual_data_logger.routing.Route
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteTextTest {
    private fun stop(wait: Double, known: Boolean = true) = LightStop("light", 0, 100.0, wait, known)
    private fun route(vararg lights: LightStop) = Route(emptyList(), emptyList(), 4_180.0, 1_500.0, lights.toList())

    @Test
    fun summary_givesTheDistanceAndTheWait() {
        assertEquals("4,2 km · 25 min, dont 1 min 10 s d'attente", route(stop(30.0), stop(40.0)).summary())
        assertEquals("4,2 km · 25 min, sans attente", route(stop(0.0)).summary())
    }

    @Test
    fun anAverageWait_doesNotLookLikeAForecast() {
        val unknown = stop(55.0, known = false)
        assertEquals("12 s", stop(12.4).markerText())
        assertEquals("?", unknown.markerText())
        assertEquals("2 feux, dont 1 de cycle inconnu : attente moyenne comptée", route(stop(0.0), unknown).lightsDetail())
        assertEquals("1 feu de cycle inconnu : attente moyenne comptée", route(unknown).lightsDetail())
        assertEquals("1 feu de cycle connu", route(stop(5.0)).lightsDetail())
        assertEquals("Aucun feu sur le parcours", route().lightsDetail())
    }

    @Test
    fun pace_isGivenPerKilometre() = assertEquals("6:05 /km", formatPace(365))
}
