package com.mobilecomputing.manual_data_logger.cycle

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForecastTest {
    /** Sunday evening: green for 30 s from 10 s after every even minute. */
    private val sunday = CyclePattern(
        windows = listOf(TimeWindow(DayKind.SUNDAY, 19 * 3600, 20 * 3600)),
        cycleSeconds = 120,
        confidence = 0.98,
        options = listOf(CycleOption(120, 0.98)),
        greenStart = Estimate(10.0, 3.0),
        greenLength = Estimate(30.0, 4.0),
        greenMeasured = false,
        sameStartEveryDay = CycleConfig.P_UNCHANGED,
        logs = 6,
        days = 1,
        lastDay = LightTime(at(6, 19)).day,
        lastLogMs = at(6, 20),
        observations = emptyList(),
        nextGreen = null
    )

    private fun known(ms: Long, vararg patterns: CyclePattern = arrayOf(sunday)) =
        LightCycle("light", patterns.toList()).at(ms) as Forecast.Known

    private fun second(hour: Int, minute: Int, second: Double, day: Int = 6) = at(day, hour, minute + second / 60)

    @Test
    fun lightTime_readsTheClockInKorea() {
        val time = LightTime(1_797_156_007_416) // 13 December 2026, 19:00:07.416
        assertEquals(DayKind.SUNDAY, time.dayKind)
        assertEquals(19 * 3600 + 7.416, time.secondOfDay, 1e-6)
        assertEquals(DayKind.WEEKDAY, LightTime(at(0, 0)).dayKind)
        assertEquals(DayKind.SATURDAY, LightTime(at(5, 23, 59.0)).dayKind)
        assertEquals(LightTime(at(6, 0)).day, LightTime(at(6, 23, 59.9)).day)
    }

    @Test
    fun countsDownToTheNextChange() {
        with(known(second(19, 20, 10.0))) {
            assertTrue(isGreen)
            assertEquals(30, secondsLeft)
            assertEquals(5.0, margin, 1e-9) // both ends are uncertain
        }
        with(known(second(19, 20, 39.5))) {
            assertTrue(isGreen)
            assertEquals(1, secondsLeft)
        }
        with(known(second(19, 20, 40.0))) {
            assertFalse(isGreen)
            assertEquals(90, secondsLeft)
            assertEquals(3.0, margin, 1e-9)
        }
        assertEquals(1, known(second(19, 22, 9.5)).secondsLeft)
        // A start just before midnight still counts after it.
        with(known(second(0, 0, 5.0), sunday.copy(greenStart = Estimate(110.0, 3.0)))) {
            assertTrue(isGreen)
            assertEquals(15, secondsLeft)
        }
    }

    @Test
    fun onePattern_holdsAtAllHoursEveryDay() {
        val unchanged = CycleConfig.P_UNCHANGED
        with(known(at(6, 19, 30.0))) {
            assertEquals(0.98 * CycleConfig.P_SAME_HOURS, reliability, 1e-9)
            assertFalse(assumed)
        }
        with(known(at(6, 3))) {
            assertEquals(0.98 * unchanged, reliability, 1e-9)
            assertTrue(assumed)
        }
        for (ms in listOf(at(7, 8), at(8, 13), at(12, 23), at(20, 3))) {
            assertEquals(0.98 * unchanged * unchanged, known(ms).reliability, 1e-9)
        }
        assertTrue("seen not to repeat", known(at(8, 13), sunday.copy(sameStartEveryDay = 0.02, days = 2)).reliability < 0.05)
    }

    @Test
    fun severalPatterns_areTrustedLessAwayFromWhenTheyWereSeen() {
        val weekday = sunday.copy(
            windows = listOf(TimeWindow(DayKind.WEEKDAY, 8 * 3600, 9 * 3600)), cycleSeconds = 160, lastLogMs = at(1, 9)
        )
        fun applies(ms: Long) = known(ms, sunday, weekday).let { assertFalse(it.assumed); it.applies }
        assertEquals(CycleConfig.P_SAME_HOURS, applies(at(13, 19)), 1e-9)
        assertEquals(CycleConfig.P_MORNING_EVENING, applies(at(9, 18)), 1e-9)
        assertEquals(CycleConfig.P_MORNING_DAY, applies(at(9, 13)), 1e-9)
        assertEquals(CycleConfig.P_NIGHT, applies(at(9, 2)), 1e-9)
    }

    @Test
    fun picksThePatternOfTheMoment() {
        val weekday = sunday.copy(
            windows = listOf(TimeWindow(DayKind.WEEKDAY, 8 * 3600, 9 * 3600)), cycleSeconds = 160, lastLogMs = at(1, 9)
        )
        assertEquals(120, known(at(13, 19), sunday, weekday).pattern.cycleSeconds)
        assertEquals(160, known(at(9, 8), sunday, weekday).pattern.cycleSeconds)
        assertEquals(160, known(at(9, 18), sunday, weekday).pattern.cycleSeconds) // rush hours are alike
    }

    @Test
    fun withoutASettledCycle_saysNothing() {
        val open = sunday.copy(confidence = 0.6, lastLogMs = at(13, 20))
        assertEquals(Forecast.Unknown(open), LightCycle("light", listOf(open)).at(at(6, 19)))
        assertEquals(Forecast.Unknown(null), LightCycle("light", emptyList()).at(at(6, 19)))
        // Newer logs that disagree weaken what was known, even before they settle anything.
        val doubted = known(at(13, 19, 30.0), sunday, open)
        assertEquals(120, doubted.pattern.cycleSeconds)
        assertEquals(known(at(13, 19, 30.0)).reliability / 2, doubted.reliability, 1e-9)
    }

    @Test
    fun matchesTheRealLight() {
        val light = SimulatedLight(150, 37, 34, seed = 8)
        val cycle = LightCycle("light", patternsOf(light.visit(6, 19)))
        val right = (0 until 600).count { (cycle.at(at(6, 20, it / 60.0)) as Forecast.Known).isGreen == light.isGreen(at(6, 20, it / 60.0)) }
        assertTrue("$right of 600 seconds", right >= 540)
    }

    /** Whatever provides the patterns, the rest only sees a [CycleSource]. */
    @Test
    fun anySourceWillDo() = runBlocking {
        val server = object : CycleSource {
            override val cycles: Flow<Map<String, LightCycle>> = flowOf(mapOf("light" to LightCycle("light", listOf(sunday))))
        }
        val phone = LocalCycleSource(flowOf(listOf(logs(SimulatedLight(120, 10, 30).visit(6, 19)))))
        for (source in listOf(server, phone)) {
            val forecast = source.cycles.first().getValue("light").at(second(19, 45, 0.0)) as Forecast.Known
            assertFalse(forecast.isGreen)
            assertEquals(70.0, forecast.secondsLeft.toDouble(), 4.0)
        }
    }
}
