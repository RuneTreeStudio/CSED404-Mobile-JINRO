package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.exp

/**
 * Walks with the phone in a pocket and GPS that cannot follow (see [Pocket]).
 *
 * A main road runs north, 16 m wide, with two crossings. A side street meets it at 0. Crossing that one
 * is not on the map, as is often the case.
 */
class PocketWalkTest {
    private val south = crossing("south", Vec(-8.0, -12.0), Vec(8.0, -12.0))
    private val north = crossing("north", Vec(-8.0, 60.0), Vec(8.0, 60.0))
    private val seeds = 1L..100L

    private fun walker(seed: Long, start: Vec, others: List<Crossing> = listOf(north)) =
        Walker(others + south, start, seed, samplesPerFix = 12, pocket = Pocket(angle = seed * 37.0 % 360))

    private class Score(val right: Int, val wrong: Int)

    /** Runs [walk] many times. It returns when the user set off on the south crossing, or null if never. */
    private fun score(
        start: Vec,
        name: String,
        others: List<Crossing> = listOf(north),
        walk: Walker.() -> Long?
    ): Score {
        var right = 0
        var wrong = 0
        for (seed in seeds) {
            val walker = walker(seed, start, others)
            val setOff = walker.walk()
            walker.engine.finish()
            val (good, bad) = walker.crossed.partition {
                setOff != null && it.crossing.id == "south" && it.direction == CrossingDirection.B_TO_A &&
                    it.startedMs - setOff in -1_500..1_500
            }
            if (good.isNotEmpty()) right++
            wrong += bad.size + maxOf(0, good.size - 1)
        }
        println("POCKET %-45s right %3d%%  wrong %d".format(name, right * 100 / seeds.count(), wrong))
        return Score(right, wrong)
    }

    @Test
    fun waitThenCross_isFoundWithoutGps() {
        val score = score(Vec(10.0, -160.0), "waits, crosses, walks on") {
            walkTo(Vec(10.0, -12.0))
            wait(60)
            val setOff = nowMs
            walkTo(Vec(-10.0, -12.0))
            walkTo(Vec(-10.0, -100.0))
            setOff
        }
        assertTrue("found ${score.right}", score.right >= 90)
        assertTrue("wrong ${score.wrong}", score.wrong <= 4)
    }

    @Test
    fun parallelCrossingNearby_isNotMistakenForIt() {
        // As far apart as GPS is wrong: often it cannot tell, and must not guess.
        val close = crossing("close", Vec(-8.0, 22.0), Vec(8.0, 22.0))
        val score = score(Vec(10.0, -160.0), "the same, 34 m from a parallel crossing", listOf(close)) {
            walkTo(Vec(10.0, -12.0))
            wait(60)
            val setOff = nowMs
            walkTo(Vec(-10.0, -12.0))
            walkTo(Vec(-10.0, -100.0))
            setOff
        }
        assertTrue("found ${score.right}", score.right >= 65)
        assertTrue("wrong ${score.wrong}", score.wrong <= 4)
    }

    @Test
    fun angleLearnedAfterwards_stillFindsTheCrossing() {
        // Nothing to learn from before: the phone was just put away.
        val score = score(Vec(10.0, -12.0), "crosses first, learns the angle later") {
            wait(60)
            val setOff = nowMs
            walkTo(Vec(-10.0, -12.0))
            walkTo(Vec(-10.0, -160.0))
            setOff
        }
        assertTrue("found ${score.right}", score.right >= 80)
        assertTrue("wrong ${score.wrong}", score.wrong <= 5)
    }

    @Test
    fun waitWithoutCrossing_infersNothing() {
        val along = score(Vec(10.0, -160.0), "waits, then walks on along the road") {
            walkTo(Vec(10.0, -12.0))
            wait(60)
            walkTo(Vec(10.0, 120.0)) // across the side street
            null
        }
        assertTrue("wrong ${along.wrong}", along.wrong <= 4)

        val back = score(Vec(10.0, -160.0), "waits, then turns back") {
            walkTo(Vec(10.0, -12.0))
            wait(60)
            walkTo(Vec(10.0, -160.0))
            null
        }
        assertTrue("wrong ${back.wrong}", back.wrong <= 4)
    }

    @Test
    fun handlingThePhoneWhileWaiting_isNotSettingOff() {
        val score = score(Vec(10.0, -160.0), "moves the phone while waiting, then crosses") {
            walkTo(Vec(10.0, -12.0))
            wait(30)
            handle(6)
            wait(30)
            val setOff = nowMs
            walkTo(Vec(-10.0, -12.0))
            walkTo(Vec(-10.0, -100.0))
            setOff
        }
        assertTrue("found ${score.right}", score.right >= 80)
        assertTrue("wrong ${score.wrong}", score.wrong <= 4)
    }

    @Test
    fun withoutGps_theLastPositionIsNotUsed() {
        val score = score(Vec(10.0, -160.0), "goes into a shop at the crossing") {
            walkTo(Vec(10.0, -12.0))
            indoors = true
            wait(120)
            walkTo(Vec(-10.0, -12.0)) // in the same direction as the crossing
            wait(20)
            null
        }
        assertEquals(0, score.wrong)
    }

    @Test
    fun takingThePhoneOutAfterAFewSteps_isNotCrossing() {
        val score = score(Vec(10.0, -160.0), "sets off, takes the phone out at once") {
            walkTo(Vec(10.0, -12.0))
            wait(60)
            walkTo(Vec(5.0, -12.0))
            engine.setScreenOn(true)
            null
        }
        assertTrue("wrong ${score.wrong}", score.wrong <= 1)
    }

    @Test
    fun longCrossing_takesItsTime() {
        val avenue = crossing("south", Vec(-25.0, -12.0), Vec(25.0, -12.0))
        var wrong = 0
        for (seed in seeds) {
            val walker = Walker(listOf(avenue), Vec(27.0, -160.0), seed, samplesPerFix = 12, pocket = Pocket(angle = 60.0))
            walker.walkTo(Vec(27.0, -12.0))
            walker.wait(60)
            walker.walkTo(Vec(-2.0, -12.0)) // 21 s, then stops on the island halfway
            walker.wait(60)
            walker.engine.finish()
            if (walker.crossed.isNotEmpty()) wrong++
        }
        println("POCKET stops halfway across an avenue                wrong $wrong")
        assertTrue("wrong $wrong", wrong <= 8) // GPS can drift over the missing metres
    }

    /** Stops are mostly short, and have nothing to do with where the user goes next. */
    @Test
    fun browsingShopsNextToACrossing_isRarelyTakenForCrossing() {
        val score = score(Vec(10.0, -160.0), "browses shops at the kerb for 10 min") {
            walkTo(Vec(12.0, -12.0))
            val random = Random(drawn().toLong())
            val end = nowMs + 600_000
            while (nowMs < end) {
                val seconds = exp(2.2 + 0.8 * random.nextGaussian()).toInt().coerceIn(2, 120)
                wait(seconds, facing = random.nextInt(360).toDouble())
                walkTo(Vec(12.0 + 20 * random.nextDouble(), -24.0 + 24 * random.nextDouble()), speed = 1.0)
            }
            null
        }
        assertTrue("wrong ${score.wrong}", score.wrong <= 35) // in over 16 hours
    }

    @Test
    fun turningOnesBackToTheRoad_isNotCrossing() {
        val score = score(Vec(10.0, -160.0), "faces the road, then walks away from it") {
            walkTo(Vec(10.0, -12.0))
            wait(60, facing = 270.0)
            walkTo(Vec(60.0, -12.0)) // as if from the other side
            null
        }
        assertTrue("wrong ${score.wrong}", score.wrong <= 3)
    }

    @Test
    fun theLongerTheWait_theSurer() {
        fun found(seconds: Int) = score(Vec(10.0, -160.0), "waits $seconds s, crosses") {
            walkTo(Vec(10.0, -12.0))
            wait(seconds, facing = 310.0)
            val setOff = nowMs
            walkTo(Vec(-10.0, -12.0))
            walkTo(Vec(-10.0, -100.0))
            setOff
        }.right
        val short = found(8)
        val medium = found(20)
        val long = found(40)
        assertTrue("$short, $medium, $long", short < medium && medium < long && long >= 85)
    }

    @Test
    fun takingThePhoneOut_forgetsItsAngle() {
        // Put back a quarter turn off, walking along the road would look like crossing it.
        val score = score(Vec(10.0, -160.0), "turns the phone at the kerb, then walks on") {
            walkTo(Vec(10.0, -12.0))
            engine.setScreenOn(true)
            wait(30)
            pocket = Pocket(angle = pocket!!.angle + 90)
            engine.setScreenOn(false)
            walkTo(Vec(10.0, 20.0))
            null
        }
        assertTrue("wrong ${score.wrong}", score.wrong <= 4)
    }
}
