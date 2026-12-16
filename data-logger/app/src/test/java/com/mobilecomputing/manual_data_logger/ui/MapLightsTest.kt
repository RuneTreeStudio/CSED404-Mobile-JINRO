package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.data.db.TrafficLight
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import com.mobilecomputing.manual_data_logger.sensing.Vec
import com.mobilecomputing.manual_data_logger.sensing.crossing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapLightsTest {
    private val mine = crossing("mine", Vec(0.0, 2.0), Vec(0.0, 18.0))
    private val theirs = crossing("theirs", Vec(2.0, 0.0), Vec(18.0, 0.0))
    private val unseen = crossing("unseen", Vec(2.0, 9.0), Vec(18.0, 9.0))
    private val tap = TrafficLightPoint(
        latitude = 0.0, longitude = 0.0, orientation = 0f, datetime = 1_000, counterValue = null, isRed = true,
        crossingId = "mine"
    )

    private fun cycles(vararg ids: String) = ids.associateWith { LightCycle(it, emptyList()) }

    @Test
    fun showsOnlyTheLightsOfTheCloud_whoeverLoggedThem() {
        val crossings = listOf(mine, theirs, unseen)
        val log = buildLightLog(listOf(TrafficLight(1, "mine")), crossings, listOf(tap), emptyList())
        val shown = mapLights(log, crossings, cycles("mine", "theirs", "local:of-someone-else"))
        assertEquals(listOf("mine", "theirs"), shown.map { it.crossing.id })
        assertEquals(log.lights.single(), shown[0].logged)
        assertNull(shown[1].logged)
        assertEquals(listOf("theirs"), mapLights(log, crossings, cycles("theirs")).map { it.crossing.id }) // mine: not sent yet
        assertEquals(emptyList<MapLight>(), mapLights(log, crossings, null)) // nothing downloaded
    }

    @Test
    fun theOtherSignalsAreLeftToLog() {
        val none = crossing("none", Vec(2.0, 30.0), Vec(18.0, 30.0), SignalStatus.NONE)
        val crossings = listOf(mine, theirs, unseen, none)
        assertEquals(listOf(mine, unseen), lightsToLog(crossings, mapLights(LightLog(), crossings, cycles("theirs"))))
    }

    @Test
    fun aSignalMissingFromTheMapIsShownUnlessTheUserSaidThereIsNone() {
        val none = theirs.copy(signal = SignalStatus.NONE)
        assertEquals(1, mapLights(LightLog(), listOf(none), cycles("theirs")).size)
        assertEquals(0, mapLights(LightLog(numbers = mapOf("theirs" to 1L)), listOf(none), cycles("theirs")).size)
    }
}
