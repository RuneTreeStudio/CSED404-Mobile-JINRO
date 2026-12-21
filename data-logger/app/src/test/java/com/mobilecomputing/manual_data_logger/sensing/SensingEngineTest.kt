package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.geo.Vec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensingEngineTest {
    private val north = crossing("north", Vec(0.0, 2.0), Vec(0.0, 18.0))
    private val east = crossing("east", Vec(2.0, 0.0), Vec(18.0, 0.0))
    private val corner = listOf(north, east)
    private val seeds = 1L..50L

    @Test
    fun waitThenCross_infersOneGreenOnTheRightCrossing() {
        var found = 0
        for (seed in seeds) {
            val walker = Walker(corner, Vec(0.0, -60.0), seed)
            walker.walkTo(Vec(0.0, 0.0))
            walker.wait(30)
            val setOff = walker.nowMs
            walker.walkTo(Vec(0.0, 40.0))
            assertTrue("seed $seed: ${walker.crossed.size} inferred", walker.crossed.size <= 1)
            walker.crossed.firstOrNull()?.let {
                found++
                assertEquals("north", it.crossing.id)
                assertEquals(CrossingDirection.A_TO_B, it.direction)
                assertEquals(setOff.toDouble(), it.startedMs.toDouble(), 2_000.0)
                assertEquals(30_000.0, it.waitMs.toDouble(), 4_000.0)
                assertTrue(it.endedMs > it.startedMs)
            }
        }
        println("WALK inferred greens found in $found of ${seeds.count()} simulated crossings")
        assertTrue("found $found", found >= seeds.count() * 0.9)
    }

    /** Seen on a real walk: GPS kept the user at the kerb as they set off, then caught up. */
    @Test
    fun acrossAWideRoad_theCrossingIsKeptUntilTheFarKerb() {
        // 31 m across, as on the video of 18 December, with the next crossing ahead after it.
        val wide = crossing("wide", Vec(0.0, 0.0), Vec(0.0, 31.0))
        val next = crossing("next", Vec(0.0, 75.0), Vec(0.0, 90.0))
        val kept = seeds.count { seed ->
            val walker = Walker(listOf(wide, next), Vec(0.0, -40.0), seed, noiseMetres = 1.0)
            walker.walkTo(Vec(0.0, -2.0))
            walker.wait(30)
            walker.walkTo(Vec(0.0, 8.0))
            val onIt = walker.modes.size
            walker.walkTo(Vec(0.0, 28.0))
            val modes = walker.modes.drop(onIt)
            val onWide = modes.count { ((it as? Mode.Detecting)?.match as? Match.Matched)?.candidate?.crossing?.id == "wide" }
            onWide >= modes.size * 0.9
        }
        assertTrue("kept $kept", kept >= seeds.count() * 0.9)
    }

    @Test
    fun gpsLaggingAtTheSetOff_stillInfersTheCrossing() {
        val road = crossing("road", Vec(0.0, 0.0), Vec(0.0, 22.0))
        val found = seeds.count { seed ->
            val walker = Walker(listOf(road), Vec(-40.0, 6.0), seed, noiseMetres = 0.2, samplesPerFix = 12)
            walker.walkTo(Vec(4.5, 6.0)) // ahead of the kerb on the map, which is a little off
            walker.wait(40)
            val setOff = walker.nowMs
            walker.walkTo(Vec(2.0, 40.0), stuckFixes = 2)
            walker.crossed.forEach { assertEquals(setOff.toDouble(), it.startedMs.toDouble(), 3_000.0) }
            walker.crossed.size == 1
        }
        assertTrue("found $found", found >= seeds.count() * 0.9)
    }

    /** Also from a real walk: turning before the far kerb, which the map puts inside the pavement. */
    @Test
    fun cuttingTheFarCorner_stillInfersTheCrossing() {
        val road = crossing("road", Vec(0.0, 0.0), Vec(0.0, 21.0))
        val found = seeds.count { seed ->
            val walker = Walker(listOf(road), Vec(-40.0, 3.0), seed, noiseMetres = 0.2, samplesPerFix = 12)
            walker.walkTo(Vec(-5.0, 3.0))
            walker.wait(40)
            walker.walkTo(Vec(-4.0, 13.0))
            walker.walkTo(Vec(2.0, 17.0))
            walker.walkTo(Vec(40.0, 19.0))
            walker.crossed.size == 1
        }
        assertTrue("found $found", found >= seeds.count() * 0.9)
    }

    /** Both kerbs are within reach of the wait, so GPS noise alone can look like having crossed. */
    @Test
    fun walkingOffNextToAShortCrossing_isNotCrossingIt() {
        val short = crossing("short", Vec(0.0, 0.0), Vec(0.0, 7.0))
        val wrong = seeds.count { seed ->
            val walker = Walker(listOf(short), Vec(-60.0, 8.0), seed, noiseMetres = 0.5, samplesPerFix = 12)
            walker.walkTo(Vec(0.0, 8.0))
            walker.wait(30)
            walker.walkTo(Vec(60.0, 8.0), stuckFixes = 10)
            walker.crossed.isNotEmpty()
        }
        assertEquals(0, wrong)
    }

    @Test
    fun turningTheCorner_infersTheCrossingActuallyWalked() {
        // Arrives heading north but crosses east, so the approach course points at the wrong one.
        for (seed in seeds) {
            val walker = Walker(corner, Vec(0.0, -60.0), seed)
            walker.walkTo(Vec(0.0, 0.0))
            walker.wait(20)
            walker.walkTo(Vec(40.0, 0.0))
            walker.crossed.forEach { assertEquals("east", it.crossing.id) }
        }
    }

    @Test
    fun crossingWithoutWaiting_infersWhenItWasGreen() {
        var found = 0
        for (seed in seeds) {
            val walker = Walker(corner, Vec(0.0, -60.0), seed)
            walker.walkTo(Vec(0.0, 2.0))
            val atKerb = walker.nowMs
            walker.walkTo(Vec(0.0, 18.0))
            val across = walker.nowMs
            walker.walkTo(Vec(0.0, 60.0))
            assertTrue("seed $seed: ${walker.crossed.size} inferred", walker.crossed.size <= 1)
            walker.crossed.firstOrNull()?.let {
                found++
                assertEquals("north", it.crossing.id)
                assertEquals(CrossingDirection.A_TO_B, it.direction)
                assertEquals(0L, it.waitMs)
                // The window may be shorter than the real crossing, but must not extend beyond it.
                assertTrue("seed $seed", it.startedMs - atKerb in -2_000..7_000)
                assertTrue("seed $seed", it.endedMs - across in -7_000..2_000)
                assertTrue("seed $seed", it.endedMs > it.startedMs)
            }
        }
        println("WALK direct crossings found in $found of ${seeds.count()} simulated crossings")
        assertTrue("found $found", found >= seeds.count() * 0.9)
    }

    @Test
    fun shortPauseAtTheKerb_isNotAWait() {
        val found = seeds.count { seed ->
            val walker = Walker(corner, Vec(0.0, -60.0), seed)
            walker.walkTo(Vec(0.0, 0.0))
            walker.wait(3)
            walker.walkTo(Vec(0.0, 40.0))
            walker.crossed.forEach { assertEquals("seed $seed", 0L, it.waitMs) }
            walker.crossed.size == 1
        }
        assertTrue("found $found", found >= seeds.count() * 0.9)
    }

    @Test
    fun crossingThereAndBack_infersBoth() {
        val walker = Walker(listOf(north), Vec(0.0, -40.0), 1, noiseMetres = 1.0)
        walker.walkTo(Vec(0.0, 50.0))
        walker.walkTo(Vec(0.0, -40.0))
        assertEquals(
            listOf(CrossingDirection.A_TO_B, CrossingDirection.B_TO_A),
            walker.crossed.map { it.direction }
        )
    }

    @Test
    fun ridingOrStoppingOnTheRoad_isNotADirectCrossing() {
        var falseIslands = 0
        for (seed in seeds) {
            val bike = Walker(corner, Vec(0.0, -60.0), seed)
            bike.walkTo(Vec(0.0, 60.0), speed = 5.0)
            assertEquals("bike, seed $seed", emptyList<Crossed>(), bike.crossed)

            val island = Walker(corner, Vec(0.0, -60.0), seed)
            island.walkTo(Vec(0.0, 10.0))
            island.wait(20)
            island.walkTo(Vec(0.0, 60.0))
            if (island.crossed.any { it.waitMs == 0L }) falseIslands++

            val oppositePavement = Walker(listOf(north), Vec(10.0, -60.0), seed)
            oppositePavement.walkTo(Vec(10.0, 60.0))
            assertEquals("opposite pavement, seed $seed", emptyList<Crossed>(), oppositePavement.crossed)
        }
        // A single stray fix can still put the stop back at the kerb.
        assertTrue("$falseIslands stops on the road taken for a crossing", falseIslands <= 2)
    }

    @Test
    fun otherMovement_infersNothing() {
        for (seed in seeds) {
            val passing = Walker(listOf(north), Vec(-60.0, -3.0), seed)
            passing.walkTo(Vec(60.0, -3.0))
            assertEquals("passing, seed $seed", emptyList<Crossed>(), passing.crossed)

            val turningBack = Walker(corner, Vec(0.0, -60.0), seed)
            turningBack.walkTo(Vec(0.0, 0.0))
            turningBack.wait(20)
            turningBack.walkTo(Vec(0.0, -60.0))
            assertEquals("turning back, seed $seed", emptyList<Crossed>(), turningBack.crossed)
        }
    }

    @Test
    fun waitingAwayFromTheKerb_isNotAWaitForTheLight() {
        for (seed in seeds) {
            val busStop = Walker(corner, Vec(0.0, -60.0), seed)
            busStop.walkTo(Vec(0.0, -20.0))
            busStop.wait(60)
            busStop.walkTo(Vec(0.0, 40.0))
            busStop.crossed.forEach { assertEquals("seed $seed", 0L, it.waitMs) }
        }
    }

    @Test
    fun modes_followTheWalk() {
        val walker = Walker(listOf(north), Vec(0.0, -120.0), 1)
        walker.walkTo(Vec(0.0, -70.0))
        val ahead = walker.engine.state.mode as Mode.Predicting
        assertEquals("north", ahead.crossing.id)
        assertEquals(72.0 / 1.4, ahead.etaSeconds, 10.0)

        walker.walkTo(Vec(0.0, 0.0))
        walker.wait(5)
        assertEquals("north", walker.engine.state.matched?.crossing?.id)
        assertEquals(Tier.AT_CROSSING, walker.engine.state.tier)
    }

    /** What the status pill says comes from these. */
    @Test
    fun state_tellsTheWaitTheCrossingAndTheGreen() {
        val walker = Walker(corner, Vec(0.0, -60.0), 1, noiseMetres = 0.5)
        walker.walkTo(Vec(0.0, 0.0))
        val stopped = walker.nowMs
        walker.wait(30)
        assertEquals(Motion.WAITING, walker.engine.state.motion)
        assertEquals(stopped.toDouble(), walker.engine.state.motionSinceMs.toDouble(), 3_000.0)
        assertFalse(walker.engine.state.onCrossing)

        walker.walkTo(Vec(0.0, 12.0))
        assertTrue("half-way across", walker.engine.state.onCrossing)
        walker.walkTo(Vec(0.0, 40.0))
        walker.wait(5)
        assertFalse("past the far kerb", walker.engine.state.onCrossing)

        val green = walker.engine.state.lastInferred!!
        assertEquals(walker.crossed.single(), green.crossed)
        assertTrue("passed on once it could be judged", green.atMs >= green.crossed.startedMs)
    }

    @Test
    fun modes_lookAheadToTheNearestCrossingWhicheverWayItRuns() {
        // Behind, then a junction ahead: first the road beside the walk, then the side street straight on.
        val behind = crossing("behind", Vec(0.0, -40.0), Vec(0.0, -25.0))
        val beside = crossing("beside", Vec(-2.0, 50.0), Vec(-18.0, 50.0))
        val straightOn = crossing("straightOn", Vec(0.0, 90.0), Vec(0.0, 105.0))
        val walker = Walker(listOf(behind, beside, straightOn), Vec(0.0, -20.0), 1, noiseMetres = 0.5)
        walker.walkTo(Vec(0.0, 0.0))
        assertEquals("behind", walker.engine.state.nearest?.crossing?.id)
        assertEquals("beside", (walker.engine.state.mode as Mode.Predicting).crossing.id)

        walker.walkTo(Vec(0.0, 55.0)) // past it, and not turning to cross it
        assertEquals("straightOn", (walker.engine.state.mode as? Mode.Predicting)?.crossing?.id)
    }

    @Test
    fun crossingAlreadyWalked_isNotPredicted() {
        val walker = Walker(listOf(north), Vec(0.0, 20.0), 1)
        walker.walkTo(Vec(0.0, 120.0))
        assertTrue(walker.modes.none { it is Mode.Predicting })
    }

    @Test
    fun stoppingAwayFromSignals_offersToAddACrossing() {
        val plain = crossing("plain", Vec(200.0, 2.0), Vec(200.0, 16.0), SignalStatus.NONE)

        val atPlain = Walker(listOf(north, plain), Vec(200.0, -40.0), 1)
        atPlain.walkTo(Vec(200.0, 0.0))
        atPlain.wait(15)
        assertEquals("plain", (atPlain.engine.state.mode as Mode.Unmapped).known?.crossing?.id)

        val nowhere = Walker(listOf(north, plain), Vec(-300.0, -40.0), 1)
        nowhere.walkTo(Vec(-300.0, 0.0))
        nowhere.wait(15)
        assertNull((nowhere.engine.state.mode as Mode.Unmapped).known)
    }

    @Test
    fun pin_settlesAnAmbiguousMatchUntilTheUserLeaves() {
        val twin = crossing("twin", Vec(4.0, 2.0), Vec(4.0, 18.0))
        val walker = Walker(listOf(north, twin), Vec(2.0, -40.0), 3, noiseMetres = 0.5)
        walker.walkTo(Vec(2.0, 0.0))
        walker.wait(5)
        val match = (walker.engine.state.mode as Mode.Detecting).match as Match.Ambiguous
        walker.engine.pin(match.candidates.first { it.crossing.id == "twin" })
        walker.wait(10)
        assertEquals("twin", walker.engine.state.matched?.crossing?.id)
        walker.walkTo(Vec(2.0, -25.0))
        assertTrue(walker.engine.state.matched?.confidence != 1.0)
    }

    @Test
    fun tiers_doNotFlapAtTheBoundaries() {
        fun changes(distances: List<Double>): Int {
            val policy = PollingPolicy()
            val tiers = distances.mapIndexed { i, d ->
                policy.update(i * 1000L, fix(0.0, 0.0, i * 1000L), d, Motion.WALKING, 0)
            }
            return tiers.zipWithNext().count { (a, b) -> a != b }
        }
        val wobble = List(40) { if (it % 2 == 0) -8.0 else 8.0 }
        assertTrue(changes(wobble.map { 30 + it }) <= 1)
        assertTrue(changes(wobble.map { 45 + it * 0.5 }) <= 1)
        assertTrue(changes(wobble.map { 150 + it }) <= 1)
        assertTrue(changes(wobble.map { 200 + it }) <= 1)
    }

    @Test
    fun stationaryTier_startsAfterAPauseAndEndsWhenTheUserMoves() {
        val policy = PollingPolicy()
        assertEquals(Tier.NEAR, policy.update(60_000, fix(0.0, 0.0, 60_000), 100.0, Motion.WAITING, 0))
        assertEquals(Tier.STATIONARY, policy.update(130_000, fix(0.0, 0.0, 130_000), 100.0, Motion.WAITING, 0))
        assertEquals(Tier.AT_CROSSING, policy.update(130_000, fix(0.0, 0.0, 130_000), 10.0, Motion.WAITING, 0))
        assertEquals(Tier.STATIONARY, policy.update(310_000, fix(0.0, 0.0, 310_000), 10.0, Motion.WAITING, 0))
        assertEquals(Tier.NEAR, policy.update(340_000, fix(60.0, 0.0, 340_000), 100.0, Motion.WAITING, 0))
    }
}
