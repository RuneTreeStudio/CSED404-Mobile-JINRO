package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CycleOption
import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Estimate
import com.mobilecomputing.manual_data_logger.cycle.Observation
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.data.db.InferredGreen
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.data.db.TrafficLight
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import com.mobilecomputing.manual_data_logger.sensing.Vec
import com.mobilecomputing.manual_data_logger.sensing.crossing
import com.mobilecomputing.manual_data_logger.sensing.latLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LightLogTest {
    private val north = crossing("north", Vec(0.0, 2.0), Vec(0.0, 18.0))
    private val east = crossing("east", Vec(2.0, 0.0), Vec(18.0, 0.0))
    private val lights = listOf(TrafficLight(1, "north"), TrafficLight(2, "east"))

    private fun tap(seconds: Int, isRed: Boolean, crossingId: String? = "north", east: Double = 0.0, north: Double = 0.0): TrafficLightPoint {
        val (lat, lon) = latLon(east, north)
        return TrafficLightPoint(
            latitude = lat, longitude = lon, orientation = 0f, datetime = seconds * 1000L,
            counterValue = null, isRed = isRed, crossingId = crossingId
        )
    }

    private fun green(seconds: Int, waited: Int, crossingId: String = "north") = InferredGreen(
        crossingId = crossingId, crossingDirection = CrossingDirection.A_TO_B, datetime = seconds * 1000L,
        endDatetime = (seconds + 12) * 1000L, waitDurationMs = waited * 1000L, confidence = 1f
    )

    private fun inferred(green: InferredGreen, vararg taps: TrafficLightPoint) =
        buildLightLog(lights, listOf(north, east), taps.toList(), listOf(green))
            .lights.first { it.crossing.id == green.crossingId }
            .entries.filterIsInstance<LightEntry.Inferred>().single()

    @Test
    fun entriesAreGroupedByLight_latestFirst() {
        val log = buildLightLog(
            lights, listOf(north, east),
            listOf(tap(100, true), tap(300, false), tap(400, true, "east"), tap(500, true, null)),
            listOf(green(200, 30))
        )
        assertEquals(listOf(2L, 1L), log.lights.map { it.number })
        assertEquals(listOf(300_000L, 200_000L, 100_000L), log.lights[1].entries.map { it.datetime })
        assertEquals(listOf(500_000L), log.unassigned.map { it.datetime })
        assertEquals(mapOf("north" to 1L, "east" to 2L), log.numbers)
    }

    @Test
    fun onlyAWaitAsLongAsARedLight_meansItTurnedGreen() {
        assertTrue(inferred(green(500, waited = 30)).turnedGreen)
        assertTrue(inferred(green(500, waited = 200)).turnedGreen)
        assertFalse(inferred(green(500, waited = 201)).turnedGreen)
        assertFalse(inferred(green(500, waited = 0)).turnedGreen)
    }

    @Test
    fun greenTappedDuringTheWait_overrulesTheTransition() {
        assertFalse(inferred(green(500, 30), tap(490, isRed = false)).turnedGreen)
        assertTrue(inferred(green(500, 30), tap(490, isRed = true)).turnedGreen)
        assertTrue(inferred(green(500, 30), tap(460, isRed = false)).turnedGreen)
        assertTrue(inferred(green(500, 30), tap(490, isRed = false, crossingId = "east")).turnedGreen)
    }

    @Test
    fun redTappedWhileCrossing_contradictsTheGreen() {
        assertTrue(inferred(green(500, 0), tap(505, isRed = true)).contradicted)
        assertFalse(inferred(green(500, 0), tap(505, isRed = false)).contradicted)
        assertFalse(inferred(green(500, 0), tap(520, isRed = true)).contradicted)

        val light = buildLightLog(lights, listOf(north), listOf(tap(400, true)), listOf(green(500, 0)))
            .lights.single()
        assertFalse(light.latest.isRed)
    }

    @Test
    fun lightsWithoutEntriesOrRejected_areHidden() {
        val rejected = crossing("north", Vec(0.0, 2.0), Vec(0.0, 18.0), SignalStatus.NONE)
        assertEquals(
            emptyList<LoggedLight>(),
            buildLightLog(lights, listOf(rejected, east), emptyList(), listOf(green(1, 0))).lights
        )
    }

    @Test
    fun assigning_offersNearbyLightsAndUsesTheNearestKerb() {
        val far = crossing("far", Vec(200.0, 0.0), Vec(216.0, 0.0))
        val plain = crossing("plain", Vec(0.0, 20.0), Vec(0.0, 36.0), SignalStatus.NONE)
        val point = tap(1, true, null, east = 0.0, north = 20.0)
        assertEquals(
            listOf("north", "east"),
            assignChoices(point, listOf(far, east, plain, north)).map { it.first.id }
        )
        val assigned = point.assignedTo(north)
        assertEquals("north", assigned.crossingId)
        assertEquals(CrossingDirection.B_TO_A, assigned.crossingDirection)

        val nowhere = point.copy(latitude = 0.0, longitude = 0.0)
        assertTrue(assignChoices(nowhere, listOf(north, east)).isEmpty())
    }

    @Test
    fun cycleLogs_followTheSameRules() {
        val taps = listOf(
            tap(0, isRed = true), tap(30, isRed = false), tap(400, isRed = true), tap(1_005, isRed = true)
        )
        val greens = listOf(green(700, waited = 40), green(800, waited = 0), green(1_000, waited = 40))
        val logs = buildLightLog(lights, listOf(north, east), taps, greens).toCycleLogs().single { it.lightId == "north" }
        assertEquals(
            listOf(
                Observation.Seen(0L, isRed = true),
                Observation.Seen(30_000L, isRed = false, changed = true),
                Observation.Seen(400_000L, isRed = true), // too long after to be the same change
                Observation.SetOff(700_000L, 660_000L),
                Observation.Green(800_000L),
                Observation.Seen(1_005_000L, isRed = true) // so the crossing at 1 000 s was on red
            ),
            logs.observations
        )
        assertEquals(16.0, logs.crossingLength, 0.5)
    }

    private fun pattern(vararg seconds: Int) = CyclePattern(
        windows = listOf(TimeWindow(DayKind.WEEKDAY, 0, 0)), cycleSeconds = 120, confidence = 0.99,
        options = listOf(CycleOption(120, 0.99)), greenStart = Estimate(0.0, 2.0), greenLength = Estimate(30.0, 5.0),
        greenMeasured = false, sameStartEveryDay = 0.9, logs = seconds.size, days = 1, lastDay = 0,
        lastLogMs = seconds.max() * 1000L, observations = seconds.map { Observation.Green(it * 1000L) },
        nextGreen = null
    )

    @Test
    fun entriesAreSplitByPattern_onlyWhenThereAreSeveral() {
        val light = buildLightLog(
            lights, listOf(north, east),
            listOf(tap(100, true), tap(110, false), tap(5000, true), tap(5012, true)),
            listOf(green(5005, waited = 0))
        ).lights.single()
        // The green crossed on red has no log of its own: it goes with the pattern of the logs around it.
        assertTrue(light.entries.filterIsInstance<LightEntry.Inferred>().single().contradicted)

        val morning = pattern(100, 110)
        val evening = pattern(5000, 5012)
        assertEquals(
            listOf(evening to listOf(5012_000L, 5005_000L, 5000_000L), morning to listOf(110_000L, 100_000L)),
            light.byPattern(listOf(morning, evening)).map { (p, entries) -> p to entries.map { it.datetime } }
        )
        assertEquals(listOf(morning to light.entries), light.byPattern(listOf(morning)))
        assertEquals(listOf(null to light.entries), light.byPattern(emptyList()))
    }
}
