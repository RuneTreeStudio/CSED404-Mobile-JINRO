package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.sensing.Candidate
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.Nearest
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import com.mobilecomputing.manual_data_logger.sensing.Vec
import com.mobilecomputing.manual_data_logger.sensing.crossing
import com.mobilecomputing.manual_data_logger.sensing.fix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SensingTextTest {
    private val north = crossing("north", Vec(0.0, 2.0), Vec(0.0, 18.0))
    private val plain = crossing("plain", Vec(-2.0, 0.0), Vec(-16.0, 0.0), SignalStatus.NONE)
    private val candidate = Candidate(north, CrossingDirection.A_TO_B, 0.9)

    private fun detail(mode: Mode, numbers: Map<String, Long> = emptyMap()) =
        SensingState(running = true, fix = fix(0.0, 0.0), mode = mode, nearest = Nearest(north, 2.0))
            .detail(numbers)

    @Test
    fun detail_namesTheMatchedLight() {
        val matched = Mode.Detecting(Match.Matched(candidate))
        assertEquals("${lightName(3)} · Vers N, en face", detail(matched, mapOf("north" to 3L)))
        assertEquals("never logged", "Vers N, en face", detail(matched))
    }

    @Test
    fun detail_givesTheArrivalTime() {
        val predicting = Mode.Predicting(north, CrossingDirection.A_TO_B, 120.0, 85.0)
        assertEquals("À 120 m, dans 1 min 25 s · Vers N, en face", detail(predicting))
        assertEquals("À 40 m, dans 30 s · Vers N, en face", detail(predicting.copy(distanceMetres = 40.0, etaSeconds = 30.0)))
    }

    @Test
    fun detail_saysWhatToDoWhenUnsure() {
        assertEquals(
            "Lequel ? Touchez-le ici ou sur la carte.",
            detail(Mode.Detecting(Match.Ambiguous(listOf(candidate, candidate))))
        )
        assertEquals("Faites-y face, téléphone à plat, ou touchez-le.", detail(Mode.Detecting(Match.None)))
        assertEquals("Faites-y face, téléphone à plat, ou touchez-le.", detail(Mode.Unmapped(null)))
        assertEquals(
            "La carte indique un passage sans feu.",
            detail(Mode.Unmapped(candidate.copy(crossing = plain)))
        )
    }

    @Test
    fun detail_fallsBackToTheNearestLight() {
        assertEquals("Feu le plus proche : 2 m", detail(Mode.Idle))
        assertNull("no position yet", SensingState(running = true).detail(emptyMap()))
    }
}
