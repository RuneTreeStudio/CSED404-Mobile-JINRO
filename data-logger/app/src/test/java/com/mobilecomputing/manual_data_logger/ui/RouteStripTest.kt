package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.routing.LightStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteStripTest {
    private fun light(metres: Double, wait: Double = 0.0, known: Boolean = true) =
        LightStop("l$metres", 0, metres, wait, known)

    /** 1000 m drawn from 0 to 1000 px; each label is 10 px per character. */
    private fun marks(lights: List<LightStop>, ahead: List<LightStop>) =
        stripMarks(lights, ahead, 1000.0, before = 0.0, start = 0f, end = 1000f, width = 1000f, gap = 6f) { it.length * 10f }

    @Test
    fun eachLight_isWhereItIsOnTheRoute_withItsWait() {
        val lights = listOf(light(200.0), light(500.0), light(900.0))
        val ahead = listOf(light(500.0, wait = 32.4), light(900.0, wait = 55.0, known = false))
        val marks = marks(lights, ahead)
        assertEquals(listOf(200f, 500f, 900f), marks.map { it.x })
        assertTrue(marks[0].passed)
        assertNull("a light passed has no wait", marks[0].label)
        assertEquals("32 s", marks[1].label)
        assertTrue(marks[1].waits)
        assertEquals("an average must not look like a forecast", "?", marks[2].label)
        assertFalse(marks[2].waits)
    }

    @Test
    fun labelsThatWouldOverlap_keepTheNextLights() {
        // The two halves of a wide road, 30 m apart: the second has no wait of its own.
        val lights = listOf(light(400.0, wait = 40.0), light(430.0), light(800.0, wait = 12.0))
        val marks = marks(lights, lights)
        assertEquals("40 s", marks[0].label)
        assertNull(marks[1].label)
        assertEquals("12 s", marks[2].label)
    }

    @Test
    fun labelsAtTheEnds_stayInsideTheStrip() {
        val lights = listOf(light(0.0, wait = 30.0), light(1000.0, wait = 30.0))
        val marks = marks(lights, lights)
        assertEquals(20f, marks[0].labelX) // 40 px wide
        assertEquals(980f, marks[1].labelX)
        assertEquals(0f, marks[0].x)
    }

    @Test
    fun aRouteReplannedOnTheWay_comesAfterWhatWasRun() {
        // 400 m run, then a new route of 600 m from there, with a light 100 m along it.
        val lights = listOf(light(100.0, wait = 20.0))
        val marks = stripMarks(lights, lights, 1000.0, before = 400.0, start = 0f, end = 1000f, width = 1000f, gap = 6f) { 40f }
        assertEquals(500f, marks.single().x)
    }

    @Test
    fun theRunner_isWhereTheyAreOnTheRoute() {
        assertEquals(250f, stripX(250.0, 1000.0, 0f, 1000f))
        assertEquals(1000f, stripX(1200.0, 1000.0, 0f, 1000f))
        assertEquals("no length", 10f, stripX(0.0, 0.0, 10f, 1000f))
    }
}
