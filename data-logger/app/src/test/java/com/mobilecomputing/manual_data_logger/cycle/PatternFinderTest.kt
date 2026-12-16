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
        assertEquals(pattern.logs, pattern.observations.size)
        assertEquals("no other light", null, pattern.nextGreen)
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
    fun unsettledNeighbours_settleEachOther() {
        // Two departures each, like two real lights downtown.
        fun crossTwice(light: SimulatedLight, first: Double, second: Double) =
            listOf(light.cross(at(7, 11, first)), light.cross(at(7, 11, second)))
        val north = crossTwice(SimulatedLight(180, 5, 22, seed = 7), 3.9, 36.9)
        val south = crossTwice(SimulatedLight(180, 100, 19, seed = 8), 46.0, 59.2)
        fun find(metresApart: Double) =
            PatternFinder.find(listOf(logs(north, "north"), logs(south, "south", east = metresApart)))
                .mapValues { it.value.patterns.single() }

        val apart = find(2_000.0)
        assertEquals(patternsOf(north).single(), apart.getValue("north"))
        assertFalse(apart.getValue("north").isSettled)
        assertFalse(apart.getValue("south").isSettled)
        for (pattern in find(150.0).values) {
            assertTrue("${pattern.options}", pattern.isSettled)
            assertEquals(180, pattern.cycleSeconds)
        }
    }

    @Test
    fun aGreenEndsBeforeTheNextLightStarts() {
        // A real crossroads: two lights start together, then one, then another.
        fun light(id: String, start: Int, length: Double, east: Double) =
            logs(SimulatedLight(120, start, 22, seed = start.toLong()).visit(6, 19), id, east, length)
        val lights = listOf(
            light("west", 14, 30.0, 0.0),
            light("east", 14, 18.0, 25.0),
            light("north", 78, 18.0, 10.0),
            light("south", 107, 24.0, 20.0)
        )
        fun green(id: String, among: List<LightLogs>) =
            PatternFinder.find(among).getValue(id).patterns.single().greenLength
        fun alone(id: String) = green(id, lights.filter { it.lightId == id })

        val longest = 120 + 14 - 107 - CycleConfig.CLEARANCE_S // until west and east start again
        assertTrue("${green("south", lights)}", green("south", lights).seconds < longest)
        with(green("south", lights)) { assertTrue("cut short, so it cannot be much longer: $this", above < below) }
        assertTrue("${alone("south")}", alone("south").seconds > longest)
        assertTrue("known better", green("north", lights).margin < alone("north").margin)
        assertEquals("starting together is no limit", alone("east"), green("east", lights.take(2)))

        val found = PatternFinder.find(lights)
        fun next(id: String) = found.getValue(id).patterns.single().nextGreen!!
        assertEquals("east starts with it", listOf("north"), next("west").lightIds)
        assertEquals(64.0, next("west").after.seconds, 4.0)
        assertEquals(listOf("east", "west"), next("south").lightIds)
        assertEquals(27.0, next("south").after.seconds, 4.0)
    }

    @Test
    fun setOffDelay_isThatOfTheScoring() {
        with(CycleEstimator.setOffDelay) {
            assertEquals(-0.86, low, 0.05)
            assertEquals(2.25, middle, 0.05)
            assertEquals(6.21, high, 0.05)
        }
    }

    /** Taps on each change of a light that starts with [evening] and stays green for 35 s. */
    private val taps = (0..2).flatMap {
        val green = at(6, 19) + ((120 - evening.phase(at(6, 19))) * 1000).toLong() + it * 120_000L
        listOf(Observation.Seen(green + 800, false, changed = true), Observation.Seen(green + 35_900, true, changed = true))
    }

    @Test
    fun tapsMeasureTheGreen() {
        val pattern = patternsOf(taps).single()
        assertTrue(pattern.greenMeasured)
        assertEquals(35.0, pattern.greenLength.seconds, 4.0)
    }

    @Test
    fun aTappedEndOutweighsTheNextLight() {
        val next = SimulatedLight(120, 14 + 29, 22, seed = 9).visit(6, 19) // starts before the taps end
        val found = PatternFinder.find(listOf(logs(taps, "tapped"), logs(next, "next", east = 20.0)))
        assertEquals(35.0, found.getValue("tapped").patterns.single().greenLength.seconds, 4.0)
    }

    @Test
    fun lightsWithoutLogs_areLeftOut() {
        assertEquals(emptyMap<String, LightCycle>(), PatternFinder.find(listOf(logs(emptyList()))))
        assertNotNull(PatternFinder.find(listOf(logs(evening.visit(6, 19)), logs(emptyList(), "empty")))["light"])
    }
}
