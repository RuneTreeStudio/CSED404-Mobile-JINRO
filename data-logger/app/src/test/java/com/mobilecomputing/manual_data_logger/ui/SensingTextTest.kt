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
        assertEquals("Light\u00A0#3 · Toward N, straight ahead", detail(matched, mapOf("north" to 3L)))
        assertEquals("never logged", "Toward N, straight ahead", detail(matched))
        assertEquals("Feu n°\u00A03 · Vers N, en face", inFrench { detail(matched, mapOf("north" to 3L)) })
    }

    @Test
    fun detail_givesTheArrivalTime() {
        val predicting = Mode.Predicting(north, CrossingDirection.A_TO_B, 120.0, 85.0)
        assertEquals("120 m away, in 1 min 25 s · Toward N, straight ahead", detail(predicting))
        assertEquals("40 m away, in 30 s · Toward N, straight ahead", detail(predicting.copy(distanceMetres = 40.0, etaSeconds = 30.0)))
        assertEquals("À 120 m, dans 1 min 25 s · Vers N, en face", inFrench { detail(predicting) })
    }

    @Test
    fun detail_saysWhatToDoWhenUnsure() {
        val ambiguous = Mode.Detecting(Match.Ambiguous(listOf(candidate, candidate)))
        assertEquals("Which one? Tap it here or on the map.", detail(ambiguous))
        assertEquals("Lequel ? Touchez-le ici ou sur la carte.", inFrench { detail(ambiguous) })
        assertEquals("Face it with the phone flat, or tap it.", detail(Mode.Detecting(Match.None)))
        assertEquals("Faites-y face, téléphone à plat, ou touchez-le.", inFrench { detail(Mode.Detecting(Match.None)) })
    }

    @Test
    fun aStopWithoutAMappedLight_readsLikeNoCrossing() {
        val unmapped = SensingState(running = true, fix = fix(0.0, 0.0), mode = Mode.Unmapped(candidate.copy(crossing = plain)))
        assertEquals("No crossing nearby", unmapped.summary())
        assertEquals("Aucun passage à proximité", inFrench { unmapped.summary() })
        assertEquals("Nearest light: 2 m", detail(Mode.Unmapped(null)))
        assertEquals("Nearest light: 2 m", detail(Mode.Unmapped(candidate.copy(crossing = plain))))
        assertEquals("Feu le plus proche : 2 m", inFrench { detail(Mode.Unmapped(null)) })
    }

    @Test
    fun gpsAndHeading_areAlwaysSaid() {
        assertEquals("Waiting for GPS", gpsLabel(null, lost = false))
        assertEquals("GPS ±6 m", gpsLabel(fix(0.0, 0.0, accuracy = 5.6f), lost = false))
        assertEquals("GPS signal lost", gpsLabel(fix(0.0, 0.0), lost = true))
        assertEquals("Heading 45° NE", headingLabel(45))
        assertEquals("Heading 0° N", headingLabel(0))
        assertEquals("Heading 340° N", headingLabel(340))
        assertEquals("Heading 225° SW", headingLabel(225))
        assertEquals("Heading unknown", headingLabel(null))
        inFrench {
            assertEquals("GPS en attente", gpsLabel(null, lost = false))
            assertEquals("Signal GPS perdu", gpsLabel(fix(0.0, 0.0), lost = true))
            assertEquals("Cap 45° NE", headingLabel(45))
            assertEquals("Cap 225° SO", headingLabel(225))
            assertEquals("Cap inconnu", headingLabel(null))
        }
    }

    @Test
    fun detail_fallsBackToTheNearestLight() {
        assertEquals("Nearest light: 2 m", detail(Mode.Idle))
        assertNull("no position yet", SensingState(running = true).detail(emptyMap()))
    }
}
