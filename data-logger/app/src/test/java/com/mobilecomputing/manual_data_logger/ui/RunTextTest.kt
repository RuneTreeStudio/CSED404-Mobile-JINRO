package com.mobilecomputing.manual_data_logger.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.TimeZone

class RunTextTest {
    private val seoul = TimeZone.getTimeZone("Asia/Seoul")
    private val morning = 1_797_719_400_000L // 20 December 2026, 07:30 in Korea

    @Test
    fun durations() {
        assertEquals("0:00", formatDuration(0))
        assertEquals("4:07", formatDuration(247_900))
        assertEquals("25:00", formatDuration(1_500_000))
        assertEquals("1:02:05", formatDuration(3_725_000))
    }

    @Test
    fun aRun_isSummedUp_withItsPaceOnceLongEnough() {
        assertEquals("4.2 km · 25:00 · 5:57 /km", runSummary(4_200.0, 1_500_000))
        assertEquals("4,2 km · 25:00 · 5:57 /km", inFrench { runSummary(4_200.0, 1_500_000) })
        assertEquals("40 m · 0:15", runSummary(40.0, 15_000))
        assertNull(averagePace(40.0, 15_000))
    }

    @Test
    fun theDistanceUnderWay_isInKilometres() {
        assertEquals("0.00 km", formatKm(0.0))
        assertEquals("0.85 km", formatKm(850.0))
        assertEquals("4.23 km", formatKm(4_234.0))
        assertEquals("4,23 km", inFrench { formatKm(4_234.0) })
    }

    @Test
    fun aRunIsNamedAfterItsStart() {
        assertEquals("Run on 20 Dec at 07:30", defaultRunName(morning, seoul))
        assertEquals("Course du 20 déc. à 07:30", inFrench { defaultRunName(morning, seoul) })
    }

    @Test
    fun aPlannedRouteIsNamedAfterWhenItWasPlanned() {
        assertEquals("Route planned on 20 Dec at 07:30", defaultPlannedName(morning, seoul))
        assertEquals("Parcours prévu le 20 déc. à 07:30", inFrench { defaultPlannedName(morning, seoul) })
    }

    @Test
    fun aSavedRun_saysHowLongItIsAndItsLights() {
        assertEquals("4.2 km · 3 lights · 20 Dec", savedRunDetail(4_200.0, 3, morning, seoul))
        assertEquals("850 m · 1 light · 20 Dec", savedRunDetail(850.0, 1, morning, seoul))
        assertEquals("850 m · no lights · 20 Dec", savedRunDetail(850.0, 0, morning, seoul))
        assertEquals("850 m · 20 Dec", savedRunDetail(850.0, null, morning, seoul))
        inFrench {
            assertEquals("4,2 km · 3 feux · 20 déc.", savedRunDetail(4_200.0, 3, morning, seoul))
            assertEquals("850 m · 1 feu · 20 déc.", savedRunDetail(850.0, 1, morning, seoul))
            assertEquals("850 m · aucun feu · 20 déc.", savedRunDetail(850.0, 0, morning, seoul))
        }
    }

    @Test
    fun aRun_isNamedAfterItsRoute_andSaysWhenItWasRun() {
        assertEquals("Evening loop", runName("Evening loop"))
        assertEquals("Planned route", runName(null))
        assertEquals("Parcours planifié", inFrench { runName(null) })
        assertEquals("4.2 km · 25:00 · 20 Dec 07:30", runDetail(4_200.0, 1_500_000, morning, seoul))
        assertEquals("4,2 km · 25:00 · 20 déc. 07:30", inFrench { runDetail(4_200.0, 1_500_000, morning, seoul) })
    }

    @Test
    fun theStopsOfARun_areCounted() {
        assertEquals("Past runs (3)", pastRunsLabel(3))
        assertEquals("Courses passées (3)", inFrench { pastRunsLabel(3) })
        assertEquals("At lights · 1 stop", atLightsDetail(1))
        assertEquals("At lights · 3 stops", atLightsDetail(3))
        assertEquals("Aux feux · 0 arrêt", inFrench { atLightsDetail(0) })
        assertEquals("Aux feux · 2 arrêts", inFrench { atLightsDetail(2) })
    }

    @Test
    fun theOtherWaitsOfARun_areOnlySaidWhenThereAreSome() {
        assertNull(otherWaitsText(0, 400))
        assertEquals("Waiting to leave 0:40", otherWaitsText(40_000, 0))
        assertEquals("Waiting to leave 0:40 · Other stops 0:20", otherWaitsText(40_000, 20_000))
        assertEquals("Attente du départ 0:40 · Autres arrêts 0:20", inFrench { otherWaitsText(40_000, 20_000) })
    }

    @Test
    fun thePaceChart_isLabelled() {
        assertEquals("0", minuteTick(0))
        assertEquals("5 min", minuteTick(5))
        assertEquals("5:00 /km", paceTick(300))
        assertEquals("Stopped", stoppedLabel())
        assertEquals("Arrêt", inFrench { stoppedLabel() })
        assertEquals(
            "Pace over time. At lights 1:45, 3 stops. Waiting to leave 0:40",
            paceDescription(105_000, 3, 40_000, 0)
        )
        assertEquals(
            "Allure au fil du temps. Aux feux 0:00, 0 arrêt",
            inFrench { paceDescription(0, 0, 0, 0) }
        )
    }
}
