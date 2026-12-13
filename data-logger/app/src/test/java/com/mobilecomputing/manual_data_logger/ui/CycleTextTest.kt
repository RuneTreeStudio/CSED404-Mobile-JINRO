package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CycleOption
import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Estimate
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CycleTextTest {
    private val pattern = CyclePattern(
        windows = listOf(TimeWindow(DayKind.SUNDAY, 68_534, 70_522)),
        cycleSeconds = 120,
        confidence = 0.9996,
        options = listOf(CycleOption(120, 0.79), CycleOption(150, 0.12)),
        greenStart = Estimate(14.0, 2.0),
        greenLength = Estimate(43.0, 14.0),
        greenMeasured = false,
        sameStartEveryDay = 0.97,
        logs = 3,
        days = 1,
        lastDay = 0,
        lastLogMs = 0
    )
    private val sure = Forecast.Known(pattern, isGreen = false, secondsLeft = 23, margin = 2.0, applies = 0.97, aligned = 1.0)

    private fun String.plain() = replace(' ', ' ')

    @Test
    fun marker_showsDoubt() {
        assertEquals("23", sure.markerText())
        assertEquals("~23", sure.copy(aligned = 0.5).markerText())
        assertEquals("the length of the green is only estimated", "~23", sure.copy(margin = 14.0).markerText())
        assertEquals("?", Forecast.Unknown(pattern).markerText())
        assertEquals("…", (null as Forecast?).markerText())
    }

    @Test
    fun trust_followsTheReliability() {
        assertEquals(Trust.HIGH, sure.trust)
        assertEquals(Trust.MEDIUM, sure.copy(aligned = 0.5).trust)
        assertEquals(Trust.LOW, sure.copy(applies = 0.13).trust)
    }

    @Test
    fun panel_explainsTheForecast() {
        assertEquals("Rouge encore 23 s (± 2 s)", sure.headline().plain())
        assertEquals(
            listOf(
                "Cycle de 120 s : sûr à 99 %", // never 100
                "Supposé valable à toute heure et tous les jours, faute de relevé contraire",
                "Le vert est supposé partir aux mêmes secondes chaque jour : vu un seul jour"
            ),
            sure.copy(assumed = true, aligned = 0.97).reasons().map { it.plain() }
        )
        assertEquals(
            listOf(
                "Relevé à un autre moment : 33 % de chances de valoir maintenant",
                "Le vert part aux mêmes secondes chaque jour"
            ),
            sure.copy(pattern = pattern.copy(days = 2), applies = 0.33, aligned = 0.99).reasons().drop(1).map { it.plain() }
        )
        assertEquals("Cycle de 120 s, dont 43 s ± 14 de vert (estimé)", pattern.summary().plain())
        assertEquals("Dimanche 19:02–19:35 · 3 relevés", pattern.origin())
        assertEquals("Cycle probable : 120 s (79 %), 150 s (12 %)", pattern.copy(confidence = 0.79).summary().plain())
    }

    @Test
    fun advice_asksForWhatIsMissing() {
        assertEquals("Notez rouge quand le vert se termine pour mesurer sa durée.", sure.advice())
        assertNull(sure.copy(pattern = pattern.copy(greenMeasured = true)).advice())
        assertEquals(
            "Pour le trouver, restez 2 ou 3 cycles et notez chaque changement de couleur.",
            Forecast.Unknown(null).advice()
        )
    }
}
