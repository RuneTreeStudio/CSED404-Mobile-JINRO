package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.sensing.Candidate
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.Nearest
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import com.mobilecomputing.manual_data_logger.sensing.Walker
import com.mobilecomputing.manual_data_logger.sensing.crossing
import com.mobilecomputing.manual_data_logger.sensing.fix
import com.mobilecomputing.manual_data_logger.sensing.latLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapHighlightsTest {
    private val north = crossing("north", Vec(0.0, 2.0), Vec(0.0, 18.0))
    private val east = crossing("east", Vec(2.0, 0.0), Vec(18.0, 0.0))
    private val distant = crossing("distant", Vec(0.0, 80.0), Vec(0.0, 95.0))
    private val plain = crossing("plain", Vec(-2.0, 0.0), Vec(-16.0, 0.0), SignalStatus.NONE)
    private val all = listOf(north, east, distant, plain)

    private fun at(mode: Mode) =
        SensingState(running = true, fix = fix(0.0, 0.0), mode = mode, nearest = Nearest(north, 2.0))

    private fun candidate(crossing: Crossing) = Candidate(crossing, CrossingDirection.A_TO_B, 0.5)

    private fun SensingState.tapOn(east: Double, north: Double): MapTap? {
        val (lat, lon) = latLon(east, north)
        return tapAt(lat, lon, 4.0, all)
    }

    private fun SensingState.tap(east: Double, north: Double): Candidate? =
        (tapOn(east, north) as? MapTap.Pick)?.candidate

    @Test
    fun highlights_followTheMode() {
        val nearest = Highlight(north, HighlightRole.NEAREST)
        assertEquals(listOf(nearest), at(Mode.Idle).highlights())
        assertEquals(listOf(nearest), at(Mode.Detecting(Match.None)).highlights())
        assertEquals(
            listOf(Highlight(east, HighlightRole.CURRENT)),
            at(Mode.Detecting(Match.Matched(candidate(east)))).highlights()
        )
        assertEquals(
            listOf(
                Highlight(east, HighlightRole.TO_VALIDATE, "1"),
                Highlight(north, HighlightRole.TO_VALIDATE, "2")
            ),
            at(Mode.Detecting(Match.Ambiguous(listOf(candidate(east), candidate(north))))).highlights()
        )
        assertEquals(
            listOf(nearest, Highlight(plain, HighlightRole.TO_VALIDATE, "?")),
            at(Mode.Unmapped(candidate(plain))).highlights()
        )
        assertEquals(emptyList<Highlight>(), SensingState().highlights())
    }

    @Test
    fun tap_picksTheCrossingUnderTheFinger() {
        val state = at(Mode.Detecting(Match.Matched(candidate(north))))
        assertEquals("east", state.tap(10.0, 1.0)?.crossing?.id) // corrects a wrong match
        assertEquals(CrossingDirection.A_TO_B, state.tap(10.0, 1.0)?.direction)
        assertNull("empty ground", state.tapOn(-10.0, -10.0))
        assertNull("out of reach", state.tapOn(0.0, 85.0))
        assertNull("not at a crossing", at(Mode.Idle).tapOn(10.0, 1.0))
    }

    @Test
    fun tap_onTheMatchedCrossingOpensItsLight() {
        val state = at(Mode.Detecting(Match.Matched(candidate(north))))
        assertEquals(MapTap.Open(north), state.tapOn(1.0, 10.0))
    }

    @Test
    fun tap_asksAboutACrossingWithoutASignal() {
        val ask = MapTap.Ask(plain)
        assertEquals(ask, at(Mode.Idle).tapOn(-10.0, 0.0))
        assertEquals(ask, at(Mode.Unmapped(null)).tapOn(-10.0, 0.0))
        // Also next to a crossing with a signal, where the app never asks by itself.
        assertEquals(ask, at(Mode.Detecting(Match.Matched(candidate(north)))).tapOn(-10.0, 0.0))

        val away = at(Mode.Idle).copy(fix = fix(60.0, 0.0))
        assertNull("out of reach", away.tapOn(-10.0, 0.0))
    }

    @Test
    fun highlights_markTheCrossingAskedAbout() {
        val asked = Highlight(plain, HighlightRole.TO_VALIDATE, "?")
        assertEquals(
            listOf(Highlight(north, HighlightRole.CURRENT), asked),
            at(Mode.Detecting(Match.Matched(candidate(north)))).highlights(plain)
        )
        val other = crossing("other", Vec(-2.0, 4.0), Vec(-16.0, 4.0), SignalStatus.NONE)
        assertEquals( // replaces the app's own guess
            listOf(Highlight(north, HighlightRole.NEAREST), asked),
            at(Mode.Unmapped(candidate(other))).highlights(plain)
        )
    }

    @Test
    fun tap_keepsTheDirectionOfASuggestion() {
        val suggested = Candidate(east, CrossingDirection.B_TO_A, 0.5)
        val state = at(Mode.Detecting(Match.Ambiguous(listOf(suggested, candidate(north)))))
        assertEquals(suggested, state.tap(10.0, 1.0))
    }

    @Test
    fun engine_reportsTheNearestCrossingWithASignal() {
        val walker = Walker(listOf(north, east, distant, plain), Vec(-60.0, 0.0), 1, noiseMetres = 0.1)
        walker.wait(1)
        val nearest = walker.engine.state.nearest!!
        assertEquals("north", nearest.crossing.id) // "plain" is closer but has no signal
        assertEquals(60.0, nearest.distanceMetres, 1.0)
    }
}
