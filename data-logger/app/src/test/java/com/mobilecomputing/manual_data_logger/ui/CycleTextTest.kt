package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CycleOption
import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Estimate
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.Observation
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CycleTextTest {
    private val pattern = CyclePattern(
        windows = listOf(TimeWindow(DayKind.SUNDAY, 68_534, 70_522)),
        cycleSeconds = 120,
        confidence = 0.9996,
        options = listOf(CycleOption(120, 0.79), CycleOption(150, 0.12)),
        greenStart = Estimate(14.0, 2.0),
        greenLength = Estimate(43.0, 14.0),
        startSeen = true,
        greenMeasured = false,
        sameStartEveryDay = 0.97,
        logs = 3,
        days = 1,
        lastDay = 0,
        lastLogMs = 0,
        nextGreen = null
    )
    private val sure = Forecast.Known(pattern, isGreen = false, secondsLeft = 23, margin = 2.0, applies = 0.97, aligned = 1.0)

    private fun String.plain() = replace(' ', ' ')

    @Test
    fun marker_showsTheSecondsLeft() {
        assertEquals("23", sure.markerText())
        assertEquals("the paleness tells the doubt, not the text", "23", sure.copy(aligned = 0.5).markerText())
        assertEquals("?", Forecast.Unknown(pattern).markerText())
    }

    @Test
    fun trust_followsTheReliability() {
        assertEquals(Trust.HIGH, sure.trust)
        assertEquals(Trust.MEDIUM, sure.copy(aligned = 0.5).trust)
        assertEquals(Trust.LOW, sure.copy(applies = 0.13).trust)
    }

    @Test
    fun panel_explainsTheForecast() {
        assertNull("the marker shows the countdown", sure.status())
        assertEquals("Cycle not known yet", Forecast.Unknown(null).status())
        assertEquals("120 s cycle with 43 s ± 14 of green (estimated)", pattern.summary().plain())
        assertEquals("Sunday 19:02–19:35 · 3 logs in total", pattern.origin())
        assertEquals("Likely cycle: 120 s (79%), 150 s (12%)", pattern.copy(confidence = 0.79).summary().plain())
        inFrench {
            assertEquals("Cycle encore inconnu", Forecast.Unknown(null).status())
            assertEquals("Cycle de 120 s, dont 43 s ± 14 de vert (estimé)", pattern.summary().plain())
            assertEquals("Dimanche 19:02–19:35 · 3 relevés au total", pattern.origin())
            assertEquals("Cycle probable : 120 s (79 %), 150 s (12 %)", pattern.copy(confidence = 0.79).summary().plain())
        }
    }

    @Test
    fun chart_saysWhatIsOnlyEstimated() {
        val chart = cycleChart(pattern, listOf(Observation.Green(0)))
        assertEquals("red ~77 s", chart.redLabel())
        assertEquals("green ~43 s", chart.greenLabel())
        assertEquals("green 43 s", cycleChart(pattern.copy(greenMeasured = true), emptyList()).greenLabel())
        assertEquals("120 s cycle: red about 77 s, then green about 43 s. 1 log over 1 visit.", chart.description())
        assertNull(chart.hiddenNote())

        val others = cycleChart(pattern, emptyList()) // a light only other people logged
        assertEquals("120 s cycle: red about 77 s, then green about 43 s.", others.description())
        assertEquals("Hatched: uncertain", others.legend())
        inFrench {
            assertEquals("rouge ~77 s", chart.redLabel())
            assertEquals("vert 43 s", cycleChart(pattern.copy(greenMeasured = true), emptyList()).greenLabel())
            assertEquals("Cycle de 120 s : rouge environ 77 s, puis vert environ 43 s. 1 relevé sur 1 passage.", chart.description())
            assertEquals("Hachures : incertain", others.legend())
        }
    }

    @Test
    fun chart_explainsEachLog() {
        fun ends(expected: String, observation: Observation) =
            assertTrue(observation.detail(), observation.detail().endsWith(expected))
        ends(" · Inferred · Left after a 42 s wait", Observation.SetOff(50_000, 8_000))
        ends(" · Inferred · Crossed without waiting", Observation.Green(0))
        ends(" · Tapped · Red, countdown 23 s", Observation.Seen(0, isRed = true, countdown = 23))
        ends(" · Tapped · Green, just after the red", Observation.Seen(0, isRed = false, changed = true))
        ends(" · Tapped · Red", Observation.Seen(0, isRed = true))
        assertEquals("Light #3 turns green here: this one must be red before.", nextGreenDetail(listOf(lightName(3))).plain())
        assertEquals(
            "Light #2 and Light #3 turn green here: this one must be red before.",
            nextGreenDetail(listOf(lightName(2), lightName(3))).plain()
        )
        inFrench {
            ends(" · Déduit · Parti après 42 s d'attente", Observation.SetOff(50_000, 8_000))
            ends(" · Déduit · Traversée sans attendre", Observation.Green(0))
            ends(" · Saisi · Rouge, compteur 23 s", Observation.Seen(0, isRed = true, countdown = 23))
            ends(" · Saisi · Vert, juste après le rouge", Observation.Seen(0, isRed = false, changed = true))
            ends(" · Saisi · Rouge", Observation.Seen(0, isRed = true))
            assertEquals("Feu n° 3 passe au vert ici : celui-ci doit être rouge avant.", nextGreenDetail(listOf(lightName(3))).plain())
        }
    }
}
