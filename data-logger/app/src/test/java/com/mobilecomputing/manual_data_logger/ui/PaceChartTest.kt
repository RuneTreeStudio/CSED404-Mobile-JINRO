package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.routing.GeoPoint
import com.mobilecomputing.manual_data_logger.routing.PacePoint
import com.mobilecomputing.manual_data_logger.routing.RunPace
import com.mobilecomputing.manual_data_logger.routing.RunStop
import com.mobilecomputing.manual_data_logger.routing.RunTrace
import com.mobilecomputing.manual_data_logger.routing.StopKind
import com.mobilecomputing.manual_data_logger.routing.TraceSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceChartTest {
    private val here = GeoPoint(36.03, 129.36)

    /** [speeds] one a second, in m/s, split into stretches. */
    private fun paceOf(
        vararg stretches: List<Double>,
        stops: List<RunStop> = emptyList(),
        cuts: List<Long> = emptyList(),
        startWaits: List<LongRange> = emptyList()
    ): RunPace {
        var ms = 0L
        val points = stretches.map { speeds -> speeds.map { PacePoint(ms, it).also { ms += 1000 } } }
        val samples = points.flatten().map { TraceSample(it.ms, here, it.speed) }
        return RunPace(RunTrace(samples, cuts, startWaits, ms - 1000, 0.0), points, stops)
    }

    @Test
    fun theTime_isMarkedEveryFewMinutes() {
        assertEquals(listOf("0", "5 min", "10 min"), timeTicks(12 * 60_000L).map { it.label })
        assertEquals(listOf(0.0, 5 / 12.0, 10 / 12.0), timeTicks(12 * 60_000L).map { it.at })
        assertEquals(listOf("0", "1 min", "2 min", "3 min"), timeTicks(3 * 60_000L + 10_000).map { it.label })
        assertEquals(listOf("0"), timeTicks(40_000).map { it.label })
        assertTrue(timeTicks(95 * 60_000L).size <= 6)
    }

    @Test
    fun thePace_runsInWholeMinutes_fasterHigherUp() {
        val pace = paceOf(List(50) { 3.0 } + List(50) { 2.5 }) // 5:33 and 6:40 /km
        val range = paceRange(pace)!!
        assertEquals(PaceRange(300, 420), range)
        val ticks = paceTicks(range)
        assertEquals(listOf("5:00 /km", "6:00 /km", "7:00 /km"), ticks.map { it.label })
        assertEquals(PACE_TOP, ticks.first().at, 1e-9)
        assertEquals(PACE_BOTTOM, ticks.last().at, 1e-9)
        assertTrue(paceY(3.0, range) < paceY(2.5, range))
    }

    @Test
    fun aStop_fallsToTheFloor_andAFewOddPaces_doNotStretchTheScale() {
        val pace = paceOf(List(100) { 3.0 } + listOf(6.5) + List(20) { 0.1 })
        val range = paceRange(pace)!!
        assertEquals(PaceRange(300, 360), range)
        assertEquals(PACE_TOP, paceY(6.5, range), 1e-9) // drawn at the top, as fast as the chart goes
        assertEquals(PACE_FLOOR, paceY(0.1, range), 1e-9)
        assertTrue(PACE_FLOOR > PACE_BOTTOM)
    }

    @Test
    fun aRunThatNeverMoved_isAllOnTheFloor() {
        val pace = paceOf(List(30) { 0.0 })
        assertNull(paceRange(pace))
        val chart = paceChart(pace)
        assertTrue(chart.paceTicks.isEmpty())
        assertTrue(chart.lines.single().all { it.y == PACE_FLOOR })
    }

    @Test
    fun theWaitsToLeave_comeFirst_andTheStopsDuringThem_areNotDrawnTwice() {
        val pace = paceOf(
            List(20) { 0.0 } + List(40) { 3.0 } + List(20) { 0.0 } + List(21) { 3.0 },
            stops = listOf(
                RunStop(0, 19_500, StopKind.START),
                RunStop(59_500, 79_500, StopKind.LIGHT)
            ),
            startWaits = listOf(0L..20_000L)
        )
        val chart = paceChart(pace)
        assertEquals(listOf(StopKind.START, StopKind.LIGHT), chart.bands.map { it.kind })
        assertEquals(0.0, chart.bands[0].from, 1e-9)
        assertEquals(0.2, chart.bands[0].to, 1e-9)
        assertEquals(0.595, chart.bands[1].from, 1e-9)
    }

    @Test
    fun aPause_breaksTheLine_whereItWasCut() {
        val pace = paceOf(List(51) { 3.0 }, List(50) { 3.0 }, cuts = listOf(50_500))
        val chart = paceChart(pace)
        assertEquals(2, chart.lines.size)
        assertEquals(listOf(0.505), chart.cuts)
        assertEquals(1.0, chart.lines.last().last().x, 1e-9)
    }
}
