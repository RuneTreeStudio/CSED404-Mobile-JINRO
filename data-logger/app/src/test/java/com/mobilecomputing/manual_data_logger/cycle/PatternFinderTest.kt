package com.mobilecomputing.manual_data_logger.cycle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PatternFinderTest {
    private val evening = SimulatedLight(120, 14, 28, seed = 1)

    private fun assertStart(expected: Int, pattern: CyclePattern, within: Double = 4.0) {
        val half = pattern.cycleSeconds / 2.0
        val error = (pattern.greenStart.seconds - expected + half).mod(2 * half) - half
        assertTrue("starts at ${pattern.greenStart}, not $expected", abs(error) <= within)
    }

    @Test
    fun oneVisit_givesOnePattern() {
        val pattern = patternsOf(evening.visit(6, 19)).single()
        assertTrue(pattern.isSettled)
        assertEquals(120, pattern.cycleSeconds)
        assertStart(14, pattern)
        assertEquals(DayKind.SUNDAY, pattern.windows.single().day)
        assertEquals(6, pattern.logs)
        assertEquals(1, pattern.days)
        assertEquals("assumed after one day", CycleConfig.P_UNCHANGED, pattern.sameStartEveryDay, 1e-6)
        assertFalse(pattern.greenMeasured)
    }

    @Test
    fun contradictingLogsOfAnotherDay_becomeTheirOwnPattern() {
        val sunday = evening.visit(6, 19)
        val alone = patternsOf(sunday).single()
        val (weekday, first) = patternsOf(sunday + SimulatedLight(160, 90, 30, seed = 2).visit(8, 19))
        assertEquals("the first pattern must not change", alone, first)
        assertEquals(160, weekday.cycleSeconds)
        assertStart(90, weekday)
        assertEquals(listOf(DayKind.WEEKDAY), weekday.windows.map { it.day })
    }

    @Test
    fun contradictingLogsAtAnotherHour_becomeTheirOwnPattern() {
        val patterns = patternsOf(evening.visit(6, 19) + SimulatedLight(100, 60, 25, seed = 3).visit(6, 12))
        assertEquals(setOf(100, 120), patterns.map { it.cycleSeconds }.toSet())
        assertTrue(patterns.all { it.isSettled && it.windows.size == 1 })
    }

    @Test
    fun agreeingLogs_joinAndShowThatTheStartRepeats() {
        val sameEvening = patternsOf(evening.visit(6, 19) + evening.visit(13, 19)).single()
        assertEquals(12, sameEvening.logs)
        assertEquals(2, sameEvening.days)
        assertTrue("${sameEvening.sameStartEveryDay}", sameEvening.sameStartEveryDay > 0.99)

        val alsoOnTuesday = patternsOf(evening.visit(6, 19) + evening.visit(8, 19)).single()
        assertEquals(setOf(DayKind.SUNDAY, DayKind.WEEKDAY), alsoOnTuesday.windows.map { it.day }.toSet())
    }

    @Test
    fun logsThatContradictNothing_joinAtAnyHourOfAnyDay() {
        val sunday = evening.visit(6, 19)
        for ((day, hour) in listOf(1 to 8, 3 to 13, 5 to 23, 6 to 3)) {
            val one = evening.cross(at(7 + day, hour, 4.0))
            assertEquals("day $day, $hour h", 7, patternsOf(sunday + one).single().logs)
        }
        // It may then be seen to change, and later logs go where they fit.
        val mornings = SimulatedLight(160, 90, 30, seed = 2)
        val patterns = patternsOf(sunday + mornings.visit(8, 8) + mornings.visit(9, 8) + evening.visit(13, 19))
        assertEquals(mapOf(120 to 12, 160 to 12), patterns.associate { it.cycleSeconds to it.logs })
    }

    @Test
    fun sameCycleStartingAtOtherSeconds_isOnePatternThatDoesNotRepeat() {
        val shifted = SimulatedLight(120, 75, 28, seed = 4)
        val pattern = patternsOf(evening.visit(6, 19) + shifted.visit(13, 19)).single()
        assertEquals(120, pattern.cycleSeconds)
        assertTrue("${pattern.sameStartEveryDay}", pattern.sameStartEveryDay < 0.05)
        assertStart(75, pattern)
    }

    @Test
    fun oneOddLog_doesNotSplitAPattern() {
        val middleOfRed = at(13, 19, 8.0).let { it + ((75 - evening.phase(it)).mod(120.0) * 1000).toLong() }
        val crossedOnRed = Observation.SetOff(middleOfRed, middleOfRed - 20_000)
        val pattern = patternsOf(evening.visit(6, 19) + crossedOnRed).single()
        assertEquals(120, pattern.cycleSeconds)
        assertTrue(pattern.isSettled)
    }

    @Test
    fun changedPlan_isKeptApartAndTheNewerOneApplies() {
        val patterns = patternsOf(evening.visit(6, 19) + SimulatedLight(150, 40, 30, seed = 5).visit(27, 19))
        assertEquals(listOf(150, 120), patterns.map { it.cycleSeconds })
        val forecast = LightCycle("light", patterns).at(at(34, 19, 10.0)) as Forecast.Known
        assertEquals(150, forecast.pattern.cycleSeconds)
    }

    @Test
    fun lightsOfOneIntersection_shareTheirCycle() {
        val beside = SimulatedLight(120, 70, 28, seed = 6)
        val found = PatternFinder.find(
            listOf(
                logs(evening.visit(6, 19), "known"),
                logs(listOf(beside.cross(at(6, 19, 12.0))), "beside", east = 30.0),
                logs(listOf(beside.cross(at(6, 19, 12.0))), "down the road", east = 300.0),
                logs(listOf(beside.cross(at(6, 19, 12.0))), "far", east = 2_000.0)
            )
        )
        val shared = found.getValue("beside").patterns.single()
        assertEquals(120, shared.cycleSeconds)
        assertTrue(shared.isSettled)

        fun chanceOf120(id: String) = found.getValue(id).patterns.single().options.find { it.seconds == 120 }?.probability ?: 0.0
        assertTrue(chanceOf120("down the road") > 2 * chanceOf120("far"))
        assertFalse("a neighbour is a hint, not a proof", found.getValue("down the road").patterns.single().isSettled)
    }

    @Test
    fun tapsMeasureTheGreen() {
        val start = at(6, 19) + ((120 - evening.phase(at(6, 19))) * 1000).toLong()
        val taps = (0..2).flatMap {
            val green = start + it * 120_000L
            listOf(Observation.Seen(green + 800, false, changed = true), Observation.Seen(green + 35_900, true, changed = true))
        }
        val pattern = patternsOf(taps).single()
        assertTrue(pattern.greenMeasured)
        assertEquals(35.0, pattern.greenLength.seconds, 4.0)
    }

    @Test
    fun lightsWithoutLogs_areLeftOut() {
        assertEquals(emptyMap<String, LightCycle>(), PatternFinder.find(listOf(logs(emptyList()))))
        assertNotNull(PatternFinder.find(listOf(logs(evening.visit(6, 19)), logs(emptyList(), "empty")))["light"])
    }
}
