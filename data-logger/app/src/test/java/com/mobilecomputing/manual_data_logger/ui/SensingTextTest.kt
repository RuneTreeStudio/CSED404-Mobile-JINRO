package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.sensing.Candidate
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.Nearest
import com.mobilecomputing.manual_data_logger.sensing.SensingState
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
    }

    @Test
    fun aStopWithoutAMappedLight_readsLikeNoCrossing() {
        val unmapped = SensingState(running = true, fix = fix(0.0, 0.0), mode = Mode.Unmapped(candidate.copy(crossing = plain)))
        assertEquals("Aucun passage à proximité", unmapped.summary())
        assertEquals("Feu le plus proche : 2 m", detail(Mode.Unmapped(null)))
        assertEquals("Feu le plus proche : 2 m", detail(Mode.Unmapped(candidate.copy(crossing = plain))))
    }

    @Test
    fun gpsAndHeading_areAlwaysSaid() {
        assertEquals("GPS en attente", gpsLabel(null, lost = false))
        assertEquals("GPS ±6 m", gpsLabel(fix(0.0, 0.0, accuracy = 5.6f), lost = false))
        assertEquals("Signal GPS perdu", gpsLabel(fix(0.0, 0.0), lost = true))
        assertEquals("Cap 45° NE", headingLabel(45))
        assertEquals("Cap 0° N", headingLabel(0))
        assertEquals("Cap 340° N", headingLabel(340))
        assertEquals("Cap inconnu", headingLabel(null))
    }

    @Test
    fun detail_fallsBackToTheNearestLight() {
        assertEquals("Feu le plus proche : 2 m", detail(Mode.Idle))
        assertNull("no position yet", SensingState(running = true).detail(emptyMap()))
    }
}
