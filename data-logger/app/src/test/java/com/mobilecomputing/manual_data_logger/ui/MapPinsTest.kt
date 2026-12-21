package com.mobilecomputing.manual_data_logger.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MapPinsTest {
    @Test
    fun pins_growWithTheZoom() {
        assertEquals(PinDetail.DOT, pinDetail(14.0, 1f))
        assertEquals(PinDetail.COMPACT, pinDetail(16.0, 1f))
        assertEquals(PinDetail.FULL, pinDetail(17.5, 1f))
    }

    @Test
    fun farPinsOfATiltedMap_areDrawnAsIfZoomedOut() {
        assertEquals("half as big: one zoom level out", PinDetail.COMPACT, pinDetail(17.5, 0.5f))
        assertEquals(PinDetail.DOT, pinDetail(17.5, 0.2f))
    }

    @Test
    fun aPinCoveringAnother_staysADot_theNextLightKeepsItsOwn() {
        val heads = listOf(
            PinHead(100f, 100f, 20f), // the next light
            PinHead(110f, 105f, 20f), // the other side of the same junction, right behind it
            PinHead(130f, 100f, 20f), // overlapping a little only
            PinHead(400f, 100f, 20f)
        )
        assertEquals(listOf(true, false, true, true), keptPins(heads))
    }
}
