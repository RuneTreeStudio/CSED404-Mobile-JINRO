package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.sensing.Candidate
import com.mobilecomputing.manual_data_logger.sensing.Crossed
import com.mobilecomputing.manual_data_logger.sensing.Inferred
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.Motion
import com.mobilecomputing.manual_data_logger.sensing.Nearest
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import com.mobilecomputing.manual_data_logger.sensing.crossing
import com.mobilecomputing.manual_data_logger.sensing.fix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        // Nor does it say where the nearest light is: the user found it of no use.
        assertNull(detail(Mode.Unmapped(null)))
        assertNull(detail(Mode.Unmapped(candidate.copy(crossing = plain))))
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

    private fun doing(motion: Motion, mode: Mode = Mode.Idle, sinceMs: Long = 0L) = SensingState(
        running = true, fix = fix(0.0, 0.0), motion = motion, mode = mode, nearest = Nearest(north, 2.0),
        motionSinceMs = sinceMs
    )

    private fun SensingState.said(nowMs: Long = 0L, numbers: Map<String, Long> = emptyMap()): String {
        val status = status(nowMs, numbers)
        return status.words + status.sinceMs?.let { " · " + formatClock(nowMs - it) }.orEmpty()
    }

    private fun SensingState.icon(nowMs: Long = 0L) = status(nowMs, emptyMap()).icon

    @Test
    fun status_timesAWaitAtARedLight() {
        val waiting = doing(Motion.WAITING, Mode.Detecting(Match.Matched(candidate)), sinceMs = 1_000L)
        assertEquals("Waiting at a red light · 0:23", waiting.said(24_500L))
        assertEquals("En attente au feu rouge · 0:23", inFrench { waiting.said(24_500L) })
        assertEquals(StatusIcon.RED_LIGHT, waiting.icon(24_500L))
        // Not facing it yet, or between two crossings: still a wait.
        assertEquals("Waiting at a red light · 0:05", doing(Motion.WAITING, Mode.Detecting(Match.None)).said(5_000L))
        // Longer than any red: the green that ends it is not taken for the end of one, and it is no longer timed.
        assertEquals("Stopped", waiting.said(202_000L))
        assertEquals(StatusIcon.STOPPED, waiting.icon(202_000L))
    }

    @Test
    fun status_doesNotTimeAStopAwayFromCrossings() {
        val stopped = doing(Motion.WAITING, Mode.Unmapped(null), sinceMs = 0L)
        assertEquals("Stopped", stopped.said(65_000L))
        assertEquals("À l'arrêt", inFrench { stopped.said(65_000L) })
        assertNull(stopped.status(65_000L, emptyMap()).sinceMs)
        assertEquals(StatusIcon.STOPPED, stopped.icon(65_000L))
        assertEquals("Stopped", doing(Motion.WAITING, Mode.Idle).said(9_999L))
    }

    @Test
    fun status_showsWhatTheUserDoes_withAnIcon() {
        val predicting = Mode.Predicting(north, CrossingDirection.A_TO_B, 120.0, 85.0)
        val near = Mode.Detecting(Match.Matched(candidate))
        assertEquals(StatusIcon.WALKING, doing(Motion.WALKING, predicting).icon())
        assertEquals(StatusIcon.RUNNING, doing(Motion.RUNNING, near).icon())
        assertEquals(StatusIcon.RUNNING, doing(Motion.RUNNING).icon())
        assertEquals("crossing", StatusIcon.WALKING, doing(Motion.WALKING, near).copy(onCrossing = true).icon())
        assertEquals(StatusIcon.VEHICLE, doing(Motion.WALKING).copy(inVehicle = true).icon())
        assertEquals(StatusIcon.SEARCHING, SensingState(running = true, motion = Motion.WALKING).icon())
        assertNull("motion not known yet", doing(Motion.UNKNOWN, near).icon())
    }

    @Test
    fun status_saysHowTheUserMoves() {
        val predicting = Mode.Predicting(north, CrossingDirection.A_TO_B, 120.0, 85.0)
        val near = Mode.Detecting(Match.Matched(candidate))
        assertEquals("Walking to a crossing", doing(Motion.WALKING, predicting).said())
        assertEquals("Running to a crossing", doing(Motion.RUNNING, predicting).said())
        assertEquals("Walking near a crossing", doing(Motion.WALKING, near).said())
        assertEquals("Running near a crossing", doing(Motion.RUNNING, near).said())
        assertEquals("Walking", doing(Motion.WALKING).said())
        assertEquals("Running", doing(Motion.RUNNING, Mode.Unmapped(null)).said())
        assertEquals("Crossing the road", doing(Motion.WALKING, near).copy(onCrossing = true).said())
        assertEquals("In a vehicle", doing(Motion.WALKING).copy(inVehicle = true).said())
        inFrench {
            assertEquals("À pied vers un passage piéton", doing(Motion.WALKING, predicting).said())
            assertEquals("En courant vers un passage piéton", doing(Motion.RUNNING, predicting).said())
            assertEquals("À pied près d'un passage piéton", doing(Motion.WALKING, near).said())
            assertEquals("En courant près d'un passage piéton", doing(Motion.RUNNING, near).said())
            assertEquals("À pied", doing(Motion.WALKING).said())
            assertEquals("En courant", doing(Motion.RUNNING).said())
            assertEquals("Traversée en cours", doing(Motion.WALKING, near).copy(onCrossing = true).said())
            assertEquals("En véhicule", doing(Motion.WALKING).copy(inVehicle = true).said())
        }
    }

    @Test
    fun status_untilTheMotionIsKnown_isTheSummary() {
        val unknown = doing(Motion.UNKNOWN, Mode.Detecting(Match.Matched(candidate)))
        assertEquals(unknown.summary(), unknown.said())
        assertEquals("Finding your position…", SensingState(running = true, motion = Motion.WALKING).said())
    }

    @Test
    fun status_saysForAMomentThatAGreenWasInferred() {
        val crossed = Crossed(north, CrossingDirection.A_TO_B, 0L, 10_000L, 30_000L, 0.9)
        val green = doing(Motion.WALKING).copy(lastInferred = Inferred(crossed, atMs = 100_000L))
        assertEquals("Green inferred · Light\u00A0#12", green.said(105_000L, mapOf("north" to 12L)))
        assertEquals("not numbered yet", "Green inferred", green.said(105_000L))
        assertEquals("Vert déduit · Feu n°\u00A012", inFrench { green.said(105_000L, mapOf("north" to 12L)) })
        assertFalse("the detail is about something else", green.status(105_000L, emptyMap()).withDetail)
        assertEquals(StatusIcon.GREEN_LIGHT, green.icon(105_000L))
        assertEquals("Walking", green.said(100_000L + GREEN_SHOWN_MS))
    }

    @Test
    fun formatClock_givesMinutesAndSeconds() {
        assertEquals("0:00", formatClock(0L))
        assertEquals("0:59", formatClock(59_999L))
        assertEquals("1:00", formatClock(60_000L))
        assertEquals("12:05", formatClock(725_000L))
        assertEquals("0:00", formatClock(-500L))
    }

    @Test
    fun detail_awayFromCrossings_isNothing() {
        assertNull(detail(Mode.Idle))
        assertNull("no position yet", SensingState(running = true).detail(emptyMap()))
    }
}
