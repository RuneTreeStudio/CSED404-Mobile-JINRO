package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.normalizeDegrees
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.exp

/**
 * Walks between tall buildings, where GPS cannot follow (see [Gps.STREET]), with the phone in the hand
 * and in a pocket. Prints what is found (`STREET` lines in the test report).
 *
 * A main road runs north, 16 m wide, with two crossings. A side street meets it at 0. Crossing that one
 * is not on the map, as is often the case.
 */
class StreetWalkTest {
    private val south = crossing("south", Vec(-8.0, -12.0), Vec(8.0, -12.0))
    private val north = crossing("north", Vec(-8.0, 60.0), Vec(8.0, 60.0))
    private val seeds = 1L..100L

    private fun hand(seed: Long) = Phone(angle = 12 * Random(seed).nextGaussian(), inHand = true)
    private fun pocket(seed: Long) = Phone(angle = seed * 37.0 % 360)

    /** When the user set off on a crossing, and in which direction. */
    private class Real(val id: String, val direction: CrossingDirection, val ms: Long)

    /** In percent of the crossings, and in all the walks. */
    private class Score(val found: Int, val wrong: Int)

    /** Takes many walks with each way of carrying the phone. [walk] returns what it really crossed. */
    private fun score(
        name: String,
        carrying: List<Pair<String, (Long) -> Phone>> = listOf("hand" to ::hand, "pocket" to ::pocket),
        start: Vec = Vec(10.0, -160.0),
        crossings: List<Crossing> = listOf(north, south),
        walk: Walker.() -> List<Real>
    ): List<Score> = carrying.map { (where, phone) ->
        var real = 0
        var found = 0
        var wrong = 0
        for (seed in seeds) {
            val walker = Walker(crossings, start, seed, samplesPerFix = 12, phone = phone(seed))
            val crossed = walker.walk()
            walker.engine.finish()
            val good = crossed.count { one ->
                walker.crossed.any {
                    it.crossing.id == one.id && it.direction == one.direction && it.startedMs - one.ms in -1_500..1_500
                }
            }
            real += crossed.size
            found += good
            wrong += walker.crossed.size - good
        }
        val percent = if (real == 0) 0 else found * 100 / real
        println("STREET %-6s %-46s %s wrong %d".format(where, name, if (real == 0) "          " else "found %3d%%".format(percent), wrong))
        Score(percent, wrong)
    }

    /** Waits at the near kerb, more or less facing the other one. */
    private fun Walker.waitToCross(seconds: Int, towards: Double = 270.0) =
        wait(seconds, facing = towards - 40 + drawn() % 80)

    private fun Walker.crossSouth(): List<Real> {
        val setOff = nowMs
        walkTo(Vec(-10.0, -12.0))
        return listOf(Real("south", CrossingDirection.B_TO_A, setOff))
    }

    @Test
    fun waitThenCross_isFoundWithoutGps() {
        val scores = score("waits, crosses, walks on") {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            crossSouth().also { walkTo(Vec(-10.0, -100.0)) }
        }
        for (it in scores) {
            assertTrue("found ${it.found}", it.found >= 88)
            assertTrue("wrong ${it.wrong}", it.wrong <= 4)
        }
    }

    @Test
    fun parallelCrossingNearby_isNotMistakenForIt() {
        // As far apart as GPS is wrong: often it cannot tell, and must not guess.
        val close = crossing("close", Vec(-8.0, 22.0), Vec(8.0, 22.0))
        val scores = score("the same, 34 m from a parallel crossing", crossings = listOf(close, south)) {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            crossSouth().also { walkTo(Vec(-10.0, -100.0)) }
        }
        for (it in scores) {
            assertTrue("found ${it.found}", it.found >= 60)
            assertTrue("wrong ${it.wrong}", it.wrong <= 4)
        }
    }

    @Test
    fun nothingKnownBefore_stillFindsTheCrossing() {
        // The phone was just taken out, or put away: it can only learn from what comes after.
        val scores = score("starts at the kerb", start = Vec(10.0, -12.0)) {
            waitToCross(60)
            crossSouth().also { walkTo(Vec(-10.0, -160.0)) }
        }
        for (it in scores) {
            assertTrue("found ${it.found}", it.found >= 80)
            assertTrue("wrong ${it.wrong}", it.wrong <= 5)
        }
    }

    @Test
    fun waitWithoutCrossing_infersNothing() {
        val along = score("waits, then walks on along the road") {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            walkTo(Vec(10.0, 120.0)) // across the side street
            emptyList()
        }
        val back = score("waits, then turns back") {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            walkTo(Vec(10.0, -160.0))
            emptyList()
        }
        val away = score("faces the road, then walks away from it") {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            walkTo(Vec(60.0, -12.0)) // as if from the other side
            emptyList()
        }
        for (it in along + back + away) assertTrue("wrong ${it.wrong}", it.wrong <= 4)
    }

    @Test
    fun handlingThePhoneWhileWaiting_isNotSettingOff() {
        val scores = score("moves the phone while waiting, then crosses") {
            walkTo(Vec(10.0, -12.0))
            waitToCross(30)
            handle(6)
            waitToCross(30)
            crossSouth().also { walkTo(Vec(-10.0, -100.0)) }
        }
        for (it in scores) {
            assertTrue("found ${it.found}", it.found >= 80)
            assertTrue("wrong ${it.wrong}", it.wrong <= 4)
        }
    }

    @Test
    fun withoutGps_theLastPositionIsNotUsed() {
        val scores = score("goes into a shop at the crossing") {
            walkTo(Vec(10.0, -12.0))
            indoors = true
            waitToCross(120)
            walkTo(Vec(-10.0, -12.0)) // in the same direction as the crossing
            wait(20)
            emptyList()
        }
        for (it in scores) assertEquals(0, it.wrong)
    }

    @Test
    fun movingThePhoneWhileCrossing_stillFindsIt() {
        fun Walker.crossesWhileMovingIt(to: Phone): List<Real> {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            val setOff = nowMs
            walkTo(Vec(7.0, -12.0))
            phone = to
            walkTo(Vec(-10.0, -12.0))
            walkTo(Vec(-10.0, -160.0))
            return listOf(Real("south", CrossingDirection.B_TO_A, setOff))
        }
        val away = score("puts the phone away as they set off", listOf("hand" to ::hand)) {
            crossesWhileMovingIt(to = Phone(angle = drawn() % 360.0))
        }.single()
        val out = score("takes it out as they set off", listOf("pocket" to ::pocket)) {
            crossesWhileMovingIt(to = Phone(angle = drawn() % 24 - 12.0, inHand = true))
        }.single()
        for (it in listOf(away, out)) {
            assertTrue("found ${it.found}", it.found >= 70)
            assertTrue("wrong ${it.wrong}", it.wrong <= 4)
        }
    }

    /** GPS may notice the second road long after the first wait. That wait was not for its light. */
    @Test
    fun secondRoadCrossedWithoutWaiting_doesNotGetTheFirstWait() {
        val second = crossing("second", Vec(-34.0, -12.0), Vec(-18.0, -12.0))
        var seen = 0
        var mistaken = 0
        for (phone in listOf(::hand, ::pocket)) for (seed in seeds) {
            val walker = Walker(listOf(south, second), Vec(10.0, -160.0), seed, samplesPerFix = 12, phone = phone(seed))
            walker.walkTo(Vec(10.0, -12.0))
            walker.waitToCross(60)
            walker.walkTo(Vec(-120.0, -12.0))
            walker.engine.finish()
            val found = walker.crossed.filter { it.crossing.id == "second" }
            seen += found.size
            mistaken += found.count { it.waitMs > 0 }
        }
        println("STREET        crosses a second road without waiting          noticed $seen times in 200, $mistaken with the wait before the first")
        assertTrue("$mistaken", mistaken <= 4) // GPS can be as wrong as the roads are far apart
    }

    @Test
    fun aFewSteps_areNotCrossing() {
        val scores = score("sets off, then stops") {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            walkTo(Vec(5.0, -12.0))
            emptyList()
        }
        for (it in scores) assertTrue("wrong ${it.wrong}", it.wrong <= 1)

        val avenue = crossing("avenue", Vec(-25.0, -12.0), Vec(25.0, -12.0))
        val island = score("stops halfway across an avenue", start = Vec(27.0, -160.0), crossings = listOf(avenue)) {
            walkTo(Vec(27.0, -12.0))
            waitToCross(60)
            walkTo(Vec(-2.0, -12.0)) // 21 s
            wait(60)
            emptyList()
        }
        for (it in island) assertTrue("wrong ${it.wrong}", it.wrong <= 8) // GPS can drift over the missing metres
    }

    /** Stops are mostly short, and have nothing to do with where the user goes next. */
    @Test
    fun browsingShopsNextToACrossing_isRarelyTakenForCrossing() {
        val scores = score("browses shops at the kerb for 10 min") {
            walkTo(Vec(12.0, -12.0))
            val random = Random(drawn().toLong())
            val end = nowMs + 600_000
            while (nowMs < end) {
                val seconds = exp(2.2 + 0.8 * random.nextGaussian()).toInt().coerceIn(2, 120)
                wait(seconds, facing = random.nextInt(360).toDouble())
                walkTo(Vec(12.0 + 20 * random.nextDouble(), -24.0 + 24 * random.nextDouble()), speed = 1.0)
            }
            emptyList()
        }
        for (it in scores) assertTrue("wrong ${it.wrong}", it.wrong <= 35) // in over 16 hours
    }

    @Test
    fun theLongerTheWait_theSurer() {
        fun found(seconds: Int) = score("waits $seconds s, crosses") {
            walkTo(Vec(10.0, -12.0))
            waitToCross(seconds)
            crossSouth().also { walkTo(Vec(-10.0, -100.0)) }
        }.map { it.found }
        val (short, medium, long) = listOf(found(8), found(20), found(40))
        for (i in short.indices) {
            assertTrue("$short, $medium, $long", short[i] < medium[i] && medium[i] < long[i] && long[i] >= 80)
        }
    }

    @Test
    fun movingThePhone_forgetsItsAngle() {
        // Put back a quarter turn off, walking along the road would look like crossing it.
        val score = score("turns the phone at the kerb, then walks on", listOf("pocket" to ::pocket)) {
            walkTo(Vec(10.0, -12.0))
            val angle = phone!!.angle
            phone = Phone(angle = 0.0, inHand = true)
            waitToCross(30)
            phone = Phone(angle + 90)
            walkTo(Vec(10.0, 20.0))
            emptyList()
        }.single()
        assertTrue("wrong ${score.wrong}", score.wrong <= 4)
    }

    /** Four crossings around a crossroads, each within 25 m of the others, walked one after the other. */
    private fun around(name: String, carrying: List<Pair<String, (Long) -> Phone>>): List<Score> {
        val corners = listOf(Vec(11.0, -11.0), Vec(-11.0, -11.0), Vec(-11.0, 11.0), Vec(11.0, 11.0))
        val crossings = listOf(
            crossing("S", Vec(8.0, -12.0), Vec(-8.0, -12.0)), crossing("W", Vec(-12.0, -8.0), Vec(-12.0, 8.0)),
            crossing("N", Vec(-8.0, 12.0), Vec(8.0, 12.0)), crossing("E", Vec(12.0, 8.0), Vec(12.0, -8.0))
        )
        return score(name, carrying, start = Vec(11.0, -100.0), crossings = crossings) {
            walkTo(corners[0])
            (1..8).map { i ->
                waitToCross(20 + drawn() % 40, towards = normalizeDegrees(270.0 + 90 * (i - 1)))
                val setOff = nowMs
                walkTo(corners[i % 4])
                Real(crossings[(i - 1) % 4].id, CrossingDirection.A_TO_B, setOff)
            }
        }
    }

    @Test
    fun goingAroundACrossroads_doesNotMixUpItsCrossings() {
        // GPS is as wrong as the crossings are far apart, so most are left out. Out of 800 each:
        for (it in around("goes twice around a crossroads", listOf("hand" to ::hand, "pocket" to ::pocket))) {
            assertTrue("found ${it.found}", it.found >= 30)
            assertTrue("wrong ${it.wrong}", it.wrong <= 20)
        }
    }

    /** On a real walk, the compass showed west all the way around a crossroads. */
    @Test
    fun stuckCompass_isNotBelieved() {
        fun stuck(seed: Long) = hand(seed).let { Phone(it.angle, inHand = true, compassStuck = true) }
        val around = around("the same, with a stuck compass", listOf("hand" to ::stuck)).single()
        assertTrue("wrong ${around.wrong}", around.wrong <= 35) // out of 800
        val score = score("waits, crosses, with a stuck compass", listOf("hand" to ::stuck)) {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            crossSouth().also { walkTo(Vec(-10.0, -100.0)) }
        }.single()
        assertTrue("found ${score.found}", score.found >= 85)
        assertTrue("wrong ${score.wrong}", score.wrong <= 4)
    }

    /** Then nothing tells whether the compass is right, so only GPS is left, as poor as it is. */
    @Test
    fun inTheHandWithoutGyroscope_onlyGpsIsUsed() {
        fun plain(seed: Long) = hand(seed).let { Phone(it.angle, inHand = true, hasGyro = false) }
        val score = score("waits, crosses, without a gyroscope", listOf("hand" to ::plain)) {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            crossSouth().also { walkTo(Vec(-10.0, -100.0)) }
        }.single()
        assertTrue("wrong ${score.wrong}", score.wrong <= 10)
    }

    @Test
    fun heldSideways_isNotTakenForPointingAhead() {
        fun sideways(seed: Long) = Phone(angle = 90.0 + seed % 2 * 180, inHand = true, heldToRead = false)
        val score = score("holds the phone sideways along the road", listOf("hand" to ::sideways)) {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            walkTo(Vec(10.0, 120.0))
            emptyList()
        }.single()
        assertTrue("wrong ${score.wrong}", score.wrong <= 2)
    }

    /** Where GPS follows, it has the last word. */
    @Test
    fun inTheOpen_gpsIsBelieved() {
        fun open(seed: Long) = hand(seed).let { Phone(it.angle, inHand = true, gps = Gps.OPEN) }
        fun wrongWay(seed: Long) = Phone(angle = 90.0 + seed % 2 * 180, inHand = true, gps = Gps.OPEN)
        val crossing = score("in the open: waits, crosses", listOf("hand" to ::open)) {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            crossSouth().also { walkTo(Vec(-10.0, -100.0)) }
        }.single()
        val along = score("in the open: walks on, phone pointing across", listOf("hand" to ::wrongWay)) {
            walkTo(Vec(10.0, -12.0))
            waitToCross(60)
            walkTo(Vec(10.0, 120.0))
            emptyList()
        }.single()
        assertTrue("found ${crossing.found}", crossing.found >= 97)
        for (it in listOf(crossing, along)) assertTrue("wrong ${it.wrong}", it.wrong <= 2)
    }
}
