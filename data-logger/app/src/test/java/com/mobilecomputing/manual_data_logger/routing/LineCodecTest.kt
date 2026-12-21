package com.mobilecomputing.manual_data_logger.routing

import org.junit.Assert.assertEquals
import org.junit.Test

class LineCodecTest {
    @Test
    fun aLine_comesBackAsItWent() {
        val line = listOf(GeoPoint(36.019123, 129.343456), GeoPoint(36.0201, 129.3449), GeoPoint(-1.5, -0.000001))
        val back = LineCodec.decode(LineCodec.encode(line))
        assertEquals(line.size, back.size)
        line.zip(back).forEach { (a, b) ->
            assertEquals(a.lat, b.lat, 1e-6)
            assertEquals(a.lon, b.lon, 1e-6)
        }
    }

    @Test
    fun noLine_isEmpty() {
        assertEquals("", LineCodec.encode(emptyList()))
        assertEquals(emptyList<GeoPoint>(), LineCodec.decode(""))
    }

    @Test
    fun theLightsOfARoute_comeBackWithoutTheirWaits() {
        val lights = listOf(
            LightStop("osm:way/1583841700", 3, 12.34, 40.0, known = true),
            LightStop("local:cd2a3a05-826d-5c35-a58b-61be1cc5f370", -1, 812.0, 0.0, known = false)
        )
        val text = LightsCodec.encode(lights)
        assertEquals("12.3 osm:way/1583841700;812.0 local:cd2a3a05-826d-5c35-a58b-61be1cc5f370", text)
        assertEquals(
            listOf(
                LightStop("osm:way/1583841700", -1, 12.3, 0.0, known = false),
                LightStop("local:cd2a3a05-826d-5c35-a58b-61be1cc5f370", -1, 812.0, 0.0, known = false)
            ),
            LightsCodec.decode(text)
        )
    }

    @Test
    fun aRouteWithoutLights_keepsAnEmptyList() {
        assertEquals("", LightsCodec.encode(emptyList()))
        assertEquals(emptyList<LightStop>(), LightsCodec.decode(""))
    }
}
