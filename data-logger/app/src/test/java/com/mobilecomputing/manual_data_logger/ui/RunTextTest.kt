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
}
