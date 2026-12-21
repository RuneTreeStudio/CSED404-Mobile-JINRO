package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.destination
import com.mobilecomputing.manual_data_logger.geo.directedFrom
import com.mobilecomputing.manual_data_logger.geo.normalizeDegrees
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.hypot

class CrossingMatcherTest {
    // A street corner: one crossing heads north, the other east.
    private val north = crossing("north", Vec(0.0, 2.0), Vec(0.0, 16.0))
    private val east = crossing("east", Vec(2.0, 0.0), Vec(16.0, 0.0))
    private val corner = listOf(north, east)

    private fun compass(degrees: Double) =
        Heading(normalizeDegrees(degrees), SensingConfig.COMPASS_SIGMA_DEG, HeadingSource.COMPASS)

    private fun matched(match: Match) = (match as Match.Matched).candidate

    @Test
    fun heading_picksBetweenPerpendicularCrossings() {
        assertEquals("north", matched(CrossingMatcher.match(fix(0.0, 0.0), compass(5.0), corner)).crossing.id)
        assertEquals("east", matched(CrossingMatcher.match(fix(0.0, 0.0), compass(95.0), corner)).crossing.id)
    }

    @Test
    fun heading_wrapsAroundNorth() {
        for (degrees in listOf(350.0, 359.9, 0.0, 10.0, 360.0)) {
            assertEquals("north", matched(CrossingMatcher.match(fix(0.0, 0.0), compass(degrees), corner)).crossing.id)
        }
    }

    @Test
    fun direction_dependsOnTheKerb() {
        assertEquals(
            CrossingDirection.A_TO_B,
            matched(CrossingMatcher.match(fix(0.0, 0.0), compass(0.0), listOf(north))).direction
        )
        assertEquals(
            CrossingDirection.B_TO_A,
            matched(CrossingMatcher.match(fix(0.0, 18.0), compass(180.0), listOf(north))).direction
        )
    }

    @Test
    fun probableLight_losesToASureOneAsCloseButIsMatchedAlone() {
        // Two parallel crossings at the same distance: only one is known to have a light.
        val probable = crossing("probable", Vec(5.0, 2.0), Vec(5.0, 16.0), SignalStatus.NEAR)
        assertEquals(
            "north",
            matched(CrossingMatcher.match(fix(2.5, 0.0), compass(0.0), listOf(north, probable))).crossing.id
        )
        assertEquals("probable", matched(CrossingMatcher.match(fix(5.0, 0.0), compass(0.0), listOf(probable))).crossing.id)
    }

    @Test
    fun parallelCrossings_areAmbiguous() {
        val twin = crossing("twin", Vec(5.0, 2.0), Vec(5.0, 16.0))
        val match = CrossingMatcher.match(fix(2.5, 0.0), compass(0.0), listOf(north, twin))
        assertEquals(setOf("north", "twin"), (match as Match.Ambiguous).candidates.map { it.crossing.id }.toSet())
    }

    @Test
    fun aLoneCrossing_isMatchedWithoutAQuestion_butNotSure() {
        // At its kerb, the phone turned aside: maybe not at a crossing at all, but if so, at this one.
        val match = CrossingMatcher.match(fix(0.0, 0.0), compass(50.0), listOf(north))
        assertEquals("north", matched(match).crossing.id)
        assertTrue(matched(match).confidence < SensingConfig.MATCH_MIN_CONFIDENCE)
        assertNull(match.sure)
        assertEquals("north", CrossingMatcher.match(fix(0.0, 0.0), compass(5.0), listOf(north)).sure?.crossing?.id)
    }

    @Test
    fun noHeading_isAmbiguousAtACornerAndClearWhenAlone() {
        assertTrue(CrossingMatcher.match(fix(0.0, 0.0), null, corner) is Match.Ambiguous)
        assertEquals("north", matched(CrossingMatcher.match(fix(0.0, 0.0), null, listOf(north))).crossing.id)
    }

    @Test
    fun facingAwayOrFarAway_isNoMatch() {
        assertEquals(Match.None, CrossingMatcher.match(fix(0.0, 0.0), compass(225.0), corner))
        assertEquals(Match.None, CrossingMatcher.match(fix(0.0, -60.0), compass(0.0), corner))
    }

    @Test
    fun unknownLocation_isNoMatch() {
        val nowhere = Fix(0, 0.0, 0.0, 5f)
        assertEquals(Match.None, CrossingMatcher.match(nowhere, compass(0.0), pohangCrossings()))
    }

    @Test
    fun compass_isCorrectedForDeclinationAndIgnoredWhenUnusable() {
        val selector = HeadingSelector().apply { declination = -8.5f; screenOn = true }
        val here = fix(0.0, 0.0, ms = 1000)
        selector.onCompass(1000, 4f, 10f)
        assertEquals(355.5, selector.select(1000, here, Motion.WAITING)!!.degrees, 0.01)

        selector.onCompass(1000, 4f, 85f) // upright
        assertEquals(null, selector.select(1000, here, Motion.WAITING))

        selector.onCompass(1000, 4f, 10f)
        selector.screenOn = false // in a pocket
        assertEquals(null, selector.select(1000, here, Motion.WAITING))

        selector.onFix(fix(0.0, 0.0, 900, speed = 1.4f, course = 90f))
        assertEquals(HeadingSource.APPROACH, selector.select(1000, here, Motion.WAITING)!!.source)
    }

    /** Stands at every kerb of every likely signal in Pohang, facing across. */
    @Test
    fun pohang_rarelyMatchesTheWrongCrossing() {
        val signalled = pohangCrossings().filter { it.hasSignal }
        assertTrue(signalled.size > 400)

        fun wrongRate(gps: Double, source: String, heading: (Double, Random) -> Heading?): Double {
            val random = Random(42)
            var right = 0; var wrong = 0; var ambiguous = 0; var offered = 0; var none = 0
            for (crossing in signalled) for (start in listOf(true, false)) repeat(10) {
                val lat = if (start) crossing.latA else crossing.latB
                val lon = if (start) crossing.lonA else crossing.lonB
                val directed = crossing.directedFrom(lat, lon)[if (start) 0 else 1]
                // Accuracy is a 68% radius. The 3 m covers map error and where people actually stand.
                val sigma = hypot(gps / 1.5, 3.0)
                val moved = Vec(random.nextGaussian() * sigma, random.nextGaussian() * sigma)
                val (fixLat, fixLon) = destination(lat, lon, moved.bearing, moved.length)
                val fix = Fix(0, fixLat, fixLon, gps.toFloat())
                when (val match = CrossingMatcher.match(fix, heading(directed.axis.bearing, random), signalled)) {
                    is Match.Matched -> if (match.candidate.crossing.id == crossing.id) right++ else wrong++
                    is Match.Ambiguous -> {
                        ambiguous++
                        if (match.candidates.any { it.crossing.id == crossing.id }) offered++
                        assertTrue("a question with one option", match.candidates.size >= 2)
                    }
                    Match.None -> none++
                }
            }
            val total = (right + wrong + ambiguous + none) / 100.0
            println(
                "BENCH %-8s GPS %2.0f m: right %.1f%%  wrong %.1f%%  ambiguous %.1f%% (right one offered %.1f%%)  none %.1f%%"
                    .format(source, gps, right / total, wrong / total, ambiguous / total, offered / total, none / total)
            )
            return wrong / total
        }

        val compass = { bearing: Double, random: Random -> compass(bearing + random.nextGaussian() * 15) }
        val at5 = wrongRate(5.0, "compass", compass)
        wrongRate(10.0, "compass", compass)
        wrongRate(5.0, "none") { _, _ -> null }
        assertTrue("wrong matches at 5 m: $at5%", at5 < 5.0)
    }
}
