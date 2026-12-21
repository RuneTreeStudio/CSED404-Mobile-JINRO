package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.sensor.CompassReading
import com.mobilecomputing.manual_data_logger.sensing.Heading
import com.mobilecomputing.manual_data_logger.sensing.HeadingSource
import org.junit.Assert.assertEquals
import org.junit.Test

class MapHeadingTest {
    private val flat = CompassReading(magneticHeading = 5f, tilt = 20f)

    @Test
    fun shownHeading_followsTheCompass_unlessGpsKnowsBetter() {
        val course = Heading(90.0, 20.0, HeadingSource.COURSE)
        val approach = Heading(90.0, 60.0, HeadingSource.APPROACH)
        assertEquals(course, shownHeading(course, flat, -9f))
        assertEquals(356.0, shownHeading(approach, flat, -9f)!!.degrees, 0.01)
        assertEquals(356.0, shownHeading(null, flat, -9f)!!.degrees, 0.01)
        assertEquals("held upright", approach, shownHeading(approach, flat.copy(tilt = 80f), -9f))
        assertEquals(null, shownHeading(null, null, -9f))
    }

    @Test
    fun turnTowards_takesTheShorterSide() {
        assertEquals(10.0, turnTowards(350.0, 30.0, 173), 0.1) // half of the turn
        assertEquals(10.0, turnTowards(30.0, 350.0, 173), 0.1)
        assertEquals(10.0, turnTowards(350.0, 10.0, 5_000), 0.1)
    }

    @Test
    fun locateButton_goesFromTheDotToTheCompass() {
        assertEquals(LocateButton.NO_PERMISSION, locateButton(granted = false, following = true, headingUp = true, choosing = false))
        assertEquals(LocateButton.CENTER, locateButton(granted = true, following = false, headingUp = true, choosing = false))
        assertEquals(LocateButton.COMPASS_OFF, locateButton(granted = true, following = true, headingUp = false, choosing = false))
        assertEquals(LocateButton.COMPASS_ON, locateButton(granted = true, following = true, headingUp = true, choosing = false))
        assertEquals(LocateButton.COMPASS_OFF, locateButton(granted = true, following = true, headingUp = true, choosing = true))
    }

    @Test
    fun locateButton_alongARoute_goesBetweenTheNavigationViewAndTheFlatMap() {
        fun button(following: Boolean, navView: Boolean) =
            locateButton(granted = true, following, headingUp = true, choosing = false, navigating = true, navView = navView)
        assertEquals(LocateButton.NAV_ON, button(following = true, navView = true))
        assertEquals(LocateButton.NAV_OFF, button(following = true, navView = false))
        assertEquals("moved away: back to the runner first", LocateButton.CENTER, button(following = false, navView = true))
    }
}
