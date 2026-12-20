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
}
