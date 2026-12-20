package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.offsetMetres
import com.mobilecomputing.manual_data_logger.sensing.crossing
import com.mobilecomputing.manual_data_logger.sensing.fix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastEntryTest {
    private val near = crossing("near", Vec(0.0, 2.0), Vec(0.0, 16.0))
    private val far = crossing("far", Vec(100.0, 2.0), Vec(100.0, 16.0))
    private val crossings = listOf(near, far)

    private fun tapAt(east: Double, north: Double) =
        fix(east, north).let { entryTapAt(it.latitude, it.longitude, 5.0, fix(0.0, 0.0), crossings) }

    @Test
    fun tap_findsTheCrossingTouched() {
        assertEquals(EntryTap.Found(near), tapAt(1.0, 8.0))
    }

    @Test
    fun tap_refusesACrossingTooFarFromTheUser() {
        assertEquals(EntryTap.TooFar, tapAt(100.0, 8.0))
    }

    @Test
    fun tap_besideTheCrossingsIsNothing() {
        assertEquals(EntryTap.Nothing, tapAt(40.0, 40.0))
    }

    @Test
    fun draft_startsAtTheUserAndGoesStraightAhead() {
        val user = fix(0.0, 0.0)
        val draft = draftCrossing(user.latitude, user.longitude, 90.0)
        val step = offsetMetres(draft.a.lat, draft.a.lon, draft.b.lat, draft.b.lon)
        assertEquals(14.0, step.length, 0.5)
        assertEquals(90.0, step.bearing, 1.0)
        assertNull(draft.problem())
    }

    @Test
    fun draft_mustGoFromKerbToKerb() {
        val user = fix(0.0, 0.0)
        val short = draftCrossing(user.latitude, user.longitude, 0.0).let { it.copy(b = it.a) }
        assertNotNull(short.problem())
        val ahead = fix(0.0, 200.0)
        val long = short.copy(b = com.mobilecomputing.manual_data_logger.routing.GeoPoint(ahead.latitude, ahead.longitude))
        assertNotNull(long.problem())
    }

    @Test
    fun title_saysWhatWasRecordedAndWhere() {
        val point = TrafficLightPoint(latitude = 0.0, longitude = 0.0, orientation = 0f, datetime = 0, counterValue = null, isRed = true)
        val saved = LastEntry(point, near, 3, null, EntryStep.Saved)
        assertEquals("Red recorded · Light\u00A0#3", saved.title())
        val lost = LastEntry(point.copy(isRed = false), null, null, null, EntryStep.Choosing)
        assertEquals("Green recorded, no crossing", lost.title())
        assertTrue(lost.detail(null).startsWith("Tap its crossing"))
        inFrench {
            assertEquals("Rouge enregistré · Feu n°\u00A03", saved.title())
            assertEquals("Vert enregistré, sans passage", lost.title())
            assertTrue(lost.detail(null).startsWith("Touchez son passage"))
        }
    }

    @Test
    fun aRefusal_isWordedInTheLanguageOfTheMoment() {
        val point = TrafficLightPoint(latitude = 0.0, longitude = 0.0, orientation = 0f, datetime = 0, counterValue = null, isRed = true)
        val refused = LastEntry(point, null, null, null, EntryStep.Choosing, problem = EntryProblem.TOO_FAR)
        assertEquals("This crossing is more than 60 m from you.", refused.detail(null))
        assertEquals("Ce passage est à plus de 60 m de vous.", inFrench { refused.detail(null) })
    }
}
