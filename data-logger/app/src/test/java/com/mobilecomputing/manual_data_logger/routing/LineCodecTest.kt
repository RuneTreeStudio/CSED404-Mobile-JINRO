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

    @Test
    fun aRunInTime_comesBackAsItWent_toATenthOfASecond() {
        val samples = listOf(
            TraceSample(0, GeoPoint(36.019123, 129.343456), 0.0),
            TraceSample(1_049, GeoPoint(36.0201, 129.3449), 3.257),
            TraceSample(2_100, GeoPoint(36.0202, 129.345), null)
        )
        val text = TraceCodec.encode(samples)
        assertEquals("0,36.019123,129.343456,0.00;10,36.020100,129.344900,3.26;21,36.020200,129.345000,", text)
        val back = TraceCodec.decode(text)
        assertEquals(listOf(0L, 1_000L, 2_100L), back.map { it.ms })
        assertEquals(listOf(0.0, 3.26, null), back.map { it.speed })
        assertEquals(samples[1].place.lat, back[1].place.lat, 1e-6)
        assertEquals(samples[1].place.lon, back[1].place.lon, 1e-6)
    }

    @Test
    fun theCutsAndWaitsOfARun_comeBack() {
        assertEquals("12000;95500", TraceCodec.encodeCuts(listOf(12_000, 95_500)))
        assertEquals(listOf(12_000L, 95_500L), TraceCodec.decodeCuts("12000;95500"))
        assertEquals("0-20000;100000-130000", TraceCodec.encodeSpans(listOf(0L..20_000L, 100_000L..130_000L)))
        assertEquals(listOf(0L..20_000L, 100_000L..130_000L), TraceCodec.decodeSpans("0-20000;100000-130000"))
    }

    @Test
    fun aRunWithoutPositions_isEmpty() {
        assertEquals("", TraceCodec.encode(emptyList()))
        assertEquals(emptyList<TraceSample>(), TraceCodec.decode(""))
        assertEquals(emptyList<Long>(), TraceCodec.decodeCuts(""))
        assertEquals(emptyList<LongRange>(), TraceCodec.decodeSpans(""))
    }
}
