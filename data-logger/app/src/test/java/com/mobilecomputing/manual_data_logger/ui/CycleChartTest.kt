package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CycleEstimator
import com.mobilecomputing.manual_data_logger.cycle.CycleOption
import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Estimate
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.cycle.LightTime
import com.mobilecomputing.manual_data_logger.cycle.NextGreen
import com.mobilecomputing.manual_data_logger.cycle.Observation
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import com.mobilecomputing.manual_data_logger.cycle.at
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class CycleChartTest {
    /** Sunday 19:mm:ss. */
    private fun t(minute: Int, second: Double) = at(6, 19, minute + second / 60)

    /** Light n° 1: green from 10 s past every even minute for about 31 s, its end never seen. */
    private fun light(vararg observations: Observation, sameStart: Double = 0.97, next: NextGreen? = null) = CyclePattern(
        windows = listOf(TimeWindow(DayKind.SUNDAY, 68_400, 71_000)),
        cycleSeconds = 120,
        confidence = 0.99,
        options = listOf(CycleOption(120, 0.99)),
        greenStart = Estimate(19 * 3600 + 10.0, 2.0),
        greenLength = Estimate(31.0, 14.0),
        greenMeasured = false,
        sameStartEveryDay = sameStart,
        logs = observations.size,
        days = 1,
        lastDay = LightTime(t(0, 0.0)).day,
        lastLogMs = observations.maxOf { it.atMs },
        observations = observations.toList(),
        nextGreen = next
    )

    private val waited = Observation.SetOff(t(0, 12.0), t(0, -30.0)) // 42 s
    private val crossed = Observation.Green(t(2, 25.0))
    private val longWait = Observation.SetOff(t(40, 12.0), t(38, 20.0)) // 112 s
    private val countdown = Observation.Seen(t(41, 30.0), isRed = true, countdown = 40)

    private val endMargin = hypot(2.0, 14.0)
    private val delay = CycleEstimator.setOffDelay

    private fun ChartReading.change() = marks.filterIsInstance<Mark.Change>().single()
    private fun ChartReading.stretch() = marks.filterIsInstance<Mark.Stretch>().single()

    @Test
    fun redComesFirst_andOnlyTheChangesAreUnsure() {
        val chart = cycleChart(light(waited))
        assertEquals("starts just after the zone of the end", 31 + endMargin + 3, chart.windowStart, 1e-9)
        val start = chart.greenStartX
        assertEquals(120 - 31 - endMargin - 3, start, 1e-9)
        assertEquals(
            listOf(ZoneKind.RED, ZoneKind.UNSURE, ZoneKind.GREEN, ZoneKind.UNSURE, ZoneKind.RED),
            chart.zones.map { it.kind }
        )
        val (_, atStart, _, atEnd) = chart.zones
        assertEquals(4.0, atStart.to - atStart.from, 1e-9)
        assertEquals(2 * endMargin, atEnd.to - atEnd.from, 1e-9)
        assertEquals(start + 31, chart.greenEndX, 1e-9)
        assertEquals(
            "a departure saw the start, nothing saw the end",
            listOf(true, false), chart.changes.map { it.observed }
        )
    }

    @Test
    fun aDeparture_showsTheWaitAndWhenTheLightProbablyTurned() {
        val reading = cycleChart(light(waited)).readings.single()
        assertFalse(reading.tapped)
        val change = reading.change()
        val setOff = cycleChart(light(waited)).x(waited.atMs)
        assertEquals(setOff - delay.middle, change.x, 1e-9)
        assertEquals("people set off up to 6 s late", setOff - delay.high, change.low, 1e-9)
        assertEquals(setOff - delay.low, change.high, 1e-9)
        assertTrue(change.toGreen)
        with(reading.stretch()) {
            assertTrue(isRed)
            assertEquals(change.x, from + length, 1e-9)
            assertEquals(42 - delay.middle, length, 1e-9)
        }
    }

    @Test
    fun aLongWait_goesOnFromTheRightEdge() {
        val reading = cycleChart(light(longWait)).readings.single()
        val stretch = reading.stretch()
        assertTrue("$stretch", stretch.from > reading.change().x)
        assertEquals(reading.change().x + 120, stretch.from + stretch.length, 1e-9)
    }

    @Test
    fun aCountdown_announcesTheChange() {
        val chart = cycleChart(light(countdown))
        val reading = chart.readings.single()
        assertTrue(reading.tapped)
        val change = reading.change()
        assertEquals("on time with the green", chart.greenStartX, change.x, 1e-6)
        assertEquals(2.47, change.high - change.x, 0.01)
        assertEquals(40.0, reading.stretch().length, 1e-9)
    }

    @Test
    fun aTapAsItChanged_isAChange() {
        val tap = Observation.Seen(t(0, 13.0), isRed = false, changed = true)
        val chart = cycleChart(light(tap))
        val change = chart.readings.single().change()
        assertTrue(change.toGreen)
        assertEquals(chart.x(tap.atMs) - delay.middle, change.x, 1e-9)
    }

    @Test
    fun visits_areRows_newestFirst() {
        val chart = cycleChart(light(waited, crossed, longWait, countdown))
        assertEquals(listOf(0, 2), chart.visitStarts)
        assertEquals(3, chart.lines)
        fun lineOf(observation: Observation) = chart.readings.single { it.observation == observation }.line
        assertEquals("they would overlap", setOf(0, 1), setOf(lineOf(longWait), lineOf(countdown)))
        assertEquals("side by side", 2, lineOf(waited))
        assertEquals(2, lineOf(crossed))
        assertEquals(0, chart.hiddenVisits)
    }

    @Test
    fun manyVisits_leaveTheOldestOut() {
        val visits = (0 until 8).map { Observation.SetOff(at(6, 8 + it, 0.2), at(6, 8 + it, 0.0)) }
        val chart = cycleChart(light(*visits.toTypedArray()))
        assertEquals(6, chart.lines)
        assertEquals(2, chart.hiddenVisits)
        assertEquals(visits.last(), chart.readings.first { it.line == 0 }.observation)
    }

    @Test
    fun otherDays_areFaded_whenTheirStartsMayDiffer() {
        val monday = Observation.Green(at(0, 19, 2.4))
        assertFalse(cycleChart(light(waited, monday)).readings.any { it.faded })
        val chart = cycleChart(light(waited, monday, sameStart = 0.3))
        assertEquals(listOf(monday), chart.readings.filter { it.faded }.map { it.observation })
    }

    @Test
    fun theCursor_agreesWithTheForecast() {
        val pattern = light(waited)
        val chart = cycleChart(pattern)
        for (now in listOf(t(1, 50.0), t(2, 20.0), t(3, 5.0))) {
            val forecast = LightCycle("light", listOf(pattern)).at(now) as Forecast.Known
            val next = if (forecast.isGreen) chart.greenEndX else chart.greenStartX
            assertEquals("$forecast", forecast.secondsLeft.toDouble(), (next - chart.x(now)).mod(120.0), 1.0)
        }
    }

    @Test
    fun theNextLight_isShownWhenItLimitsTheGreen() {
        val near = cycleChart(light(waited, next = NextGreen(listOf("b"), Estimate(36.0, 3.0)))).next!!
        assertEquals(cycleChart(light(waited)).greenStartX + 36, near.x, 1e-9)
        assertNull("long after the green", cycleChart(light(waited, next = NextGreen(listOf("b"), Estimate(63.0, 3.0)))).next)
    }

    @Test
    fun aTap_findsTheClosestReading() {
        val chart = cycleChart(light(waited, crossed, longWait, countdown))
        val green = chart.x(crossed.atMs)
        assertSame(crossed, chart.readingAt(green + 1, line = 2, tolerance = 2.0)?.observation)
        assertSame("on its wait", waited, chart.readingAt(50.0, line = 2, tolerance = 2.0)?.observation)
        assertNull(chart.readingAt(green + 10, line = 2, tolerance = 2.0))
        assertNull(chart.readingAt(green, line = 5, tolerance = 2.0))
    }
}
