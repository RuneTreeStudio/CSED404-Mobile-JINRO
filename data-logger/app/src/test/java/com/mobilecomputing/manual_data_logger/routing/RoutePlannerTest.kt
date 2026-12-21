package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.cycle.CycleOption
import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Estimate
import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.cycle.LightTime
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import com.mobilecomputing.manual_data_logger.cycle.at
import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

private const val SPEED = 3.0
private val NO_WAIT = LightWaits { _, _ -> 0.0 }

class RoutePlannerTest {
    /** Junctions by name, in metres east and north of a point in Pohang. */
    private class Town {
        private val names = mutableListOf<String>()
        private val junctions = mutableListOf<GeoPoint>()
        private val streets = mutableListOf<Street>()

        fun junction(name: String, x: Double, y: Double) {
            names += name
            val (lat, _) = destination(36.03, 129.36, 0.0, y)
            val (_, lon) = destination(36.03, 129.36, 90.0, x)
            junctions += GeoPoint(lat, lon)
        }

        operator fun get(name: String) = names.indexOf(name)

        /** [at] gives how to cross this street at its ends, [offset] where one walks beside its line. */
        fun street(
            from: String,
            to: String,
            kind: StreetKind = StreetKind.PATH,
            at: Map<String, CrossingRule> = emptyMap(),
            offset: Double = 0.0,
            median: Median? = null
        ) {
            val line = listOf(junctions[this[from]], junctions[this[to]])
            fun rule(end: String) = at[end] ?: CrossingRule.Free
            streets += Street(this[from], this[to], kind, rule(from), rule(to), line, offset, median)
        }

        fun graph() = StreetGraph(junctions, streets)
    }

    private fun StreetGraph.plan(
        from: Int, to: Int, waits: LightWaits, departureMs: Long = 0, preferences: Preferences = Preferences()
    ) = RoutePlanner(this).plan(cornersOf(from), to, departureMs, SPEED, waits, preferences)

    /** A road going north and south, crossed from west to east at M, with a light on either side of M. */
    private fun crossroads(rule: CrossingRule = CrossingRule.AtLight("light")) = Town().apply {
        junction("west", -300.0, 0.0)
        junction("M", 0.0, 0.0)
        junction("east", 300.0, 0.0)
        junction("north", 0.0, 300.0)
        junction("south", 0.0, -300.0)
        street("west", "M")
        street("M", "east")
        street("M", "north", StreetKind.MAIN, mapOf("M" to rule))
        street("M", "south", StreetKind.MAIN, mapOf("M" to rule))
    }

    @Test
    fun goingStraightOver_meansCrossingTheRoad() {
        val town = crossroads()
        val route = town.graph().plan(town["west"], town["east"], { _, _ -> 40.0 })!!

        assertEquals(600.0, route.metres, 5.0)
        assertEquals(listOf("light"), route.lights.map { it.lightId })
        assertEquals(300.0, route.lights.single().metres, 3.0)
        assertEquals(240.0, route.seconds, 2.0)
    }

    @Test
    fun turningOnTheSamePavement_needsNoCrossing() {
        val town = crossroads()
        for (corner in listOf("north", "south")) {
            assertTrue(town.graph().plan(town["west"], town[corner], { _, _ -> 40.0 })!!.lights.isEmpty())
        }
    }

    @Test
    fun aLargeRoadWithoutCrossing_isNotCrossed() {
        val town = crossroads(CrossingRule.Impossible)
        // Only by going around the end of the road, 300 m away.
        assertEquals(1200.0, town.graph().plan(town["west"], town["east"], NO_WAIT)!!.metres, 5.0)
    }

    /** From A to B, straight over a light or around by a quiet way, [longer] metres longer, without any light. */
    private fun twoWays(longer: Double) = Town().apply {
        val side = longer / 2
        junction("A", 0.0, 0.0)
        junction("light", 500.0, 0.0)
        junction("B", 1000.0, 0.0)
        junction("A2", 0.0, side)
        junction("B2", 1000.0, side)
        junction("up", 500.0, 400.0)
        junction("down", 500.0, -400.0)
        street("A", "light")
        street("light", "B")
        street("light", "up", StreetKind.MAIN, mapOf("light" to CrossingRule.AtLight("light")))
        street("light", "down", StreetKind.MAIN, mapOf("light" to CrossingRule.AtLight("light")))
        street("A", "A2")
        street("A2", "B2")
        street("B2", "B")
    }

    @Test
    fun aDetourIsTaken_onlyIfTheWaitIsWorse() {
        val town = twoWays(longer = 100.0) // 33 s of running
        assertEquals(1, town.graph().plan(town["A"], town["B"], { _, _ -> 10.0 })!!.lights.size)
        assertEquals(0, town.graph().plan(town["A"], town["B"], { _, _ -> 60.0 })!!.lights.size)
    }

    @Test
    fun aDetourIsNeverTooLong() {
        val town = twoWays(longer = 300.0)
        assertEquals(1, town.graph().plan(town["A"], town["B"], { _, _ -> 500.0 })!!.lights.size)
    }

    @Test
    fun theWaitIsTheOneAtTheTimeOfArrival() {
        val town = twoWays(longer = 100.0)
        // Red for 60 s, then green for 60 s. The runner is there after 167 s.
        val waits = LightWaits { _, ms -> (60 - (ms / 1000.0) % 120).coerceAtLeast(0.0) }
        val onGreen = town.graph().plan(town["A"], town["B"], waits, departureMs = 0)!! // 47 s into a red
        val onRed = town.graph().plan(town["A"], town["B"], waits, departureMs = 80_000)!! // 7 s into a red
        assertEquals(1, onGreen.lights.size)
        assertEquals(13.0, onGreen.waitSeconds, 1.0)
        assertEquals(0, onRed.lights.size)
    }

    @Test
    fun anUnknownLight_countsAsAnAverageWait() {
        val town = crossroads()
        val stop = town.graph().plan(town["west"], town["east"], { _, _ -> null })!!.lights.single()
        assertEquals(RoutingConfig.UNKNOWN_WAIT_S, stop.waitSeconds, 0.0)
        assertTrue(!stop.known)
    }

    @Test
    fun aPleasantStreetIsPreferred_ifItIsHardlyLonger() {
        fun town(longer: Double) = Town().apply {
            junction("A", 0.0, 0.0)
            junction("B", 1000.0, 0.0)
            junction("park", 0.0, longer / 2)
            junction("park2", 1000.0, longer / 2)
            street("A", "B", StreetKind.MAIN)
            street("A", "park")
            street("park", "park2")
            street("park2", "B")
        }
        for ((longer, metres) in listOf(100.0 to 1100.0, 300.0 to 1000.0)) {
            val town = town(longer)
            assertEquals(metres, town.graph().plan(town["A"], town["B"], NO_WAIT)!!.metres, 5.0)
        }
    }

    @Test
    fun bothHalvesOfAWideRoad_areWaitedForOnce() {
        val rule = CrossingRule.AtLight("light")
        val town = Town().apply {
            junction("west", -300.0, 0.0)
            junction("M1", 0.0, 0.0)
            junction("M2", 15.0, 0.0)
            junction("east", 300.0, 0.0)
            street("west", "M1")
            street("M1", "M2")
            street("M2", "east")
            for ((m, x) in listOf("M1" to 0.0, "M2" to 15.0)) {
                junction("$m-north", x, 200.0)
                junction("$m-south", x, -200.0)
                street(m, "$m-north", StreetKind.MAIN, mapOf(m to rule))
                street(m, "$m-south", StreetKind.MAIN, mapOf(m to rule))
            }
        }
        assertEquals(1, town.graph().plan(town["west"], town["east"], { _, _ -> 40.0 })!!.lights.size)
    }

    @Test
    fun cycleWaits_readTheEstimatedCycles() {
        val evening = at(day = 0, hour = 19)
        val start = LightTime(evening).secondOfDay
        val pattern = CyclePattern(
            windows = listOf(TimeWindow(DayKind.WEEKDAY, 18 * 3600, 20 * 3600)),
            cycleSeconds = 120,
            confidence = 0.98,
            options = listOf(CycleOption(120, 0.98)),
            greenStart = Estimate(start, 1.0),
            greenLength = Estimate(30.0, 1.0),
            startSeen = true,
            greenMeasured = true,
            sameStartEveryDay = 0.97,
            logs = 6,
            days = 1,
            lastDay = LightTime(evening).day,
            lastLogMs = evening,
            nextGreen = null
        )
        val waits = CycleWaits(listOf(LightCycle("sure", listOf(pattern)), LightCycle("unsure", listOf(pattern.copy(confidence = 0.5)))))
        assertEquals(0.0, waits.secondsAt("sure", evening + 10_000)!!, 0.0)
        assertEquals(80.0, waits.secondsAt("sure", evening + 40_000)!!, 0.0)
        assertEquals(92.0, waits.secondsAt("sure", evening + 28_000)!!, 0.0) // too late in this green
        assertNull(waits.secondsAt("unsure", evening))
        assertNull(waits.secondsAt("other", evening))
    }

    /** [crossroads], where one walks 3 m from the middle of the small streets and 10 m from the middle of the road. */
    private fun wideCrossroads() = Town().apply {
        junction("west", -300.0, 0.0)
        junction("M", 0.0, 0.0)
        junction("east", 300.0, 0.0)
        junction("north", 0.0, 300.0)
        junction("south", 0.0, -300.0)
        street("west", "M", StreetKind.QUIET, offset = 3.0)
        street("M", "east", StreetKind.QUIET, offset = 3.0)
        val light = mapOf("M" to CrossingRule.AtLight("light"))
        street("M", "north", StreetKind.MAIN, light, offset = 10.0)
        street("M", "south", StreetKind.MAIN, light, offset = 10.0)
    }

    /** Metres east and north of the middle of [wideCrossroads]. */
    private fun GeoPoint.local() = offset(GeoPoint(36.03, 129.36), this)

    @Test
    fun theRouteIsDrawnOnThePavement_andOverTheRoadFromKerbToKerb() {
        val town = wideCrossroads()
        val route = town.graph().plan(town["west"], town["east"], { _, _ -> 40.0 })!!
        val drawn = route.drawn.line.map { it.local() }

        // Along one side of the small street, all the way: the line never runs in its middle. Its ends are dead ends,
        // where the route starts and stops at the end of the street itself.
        val side = drawn[1].y
        assertEquals(3.0, abs(side), 0.1)
        assertTrue(drawn.drop(1).dropLast(1).all { abs(it.y - side) < 0.1 })
        // Over the road, from one kerb to the other, 10 m on either side of its middle.
        val kerb = drawn.indexOfFirst { abs(it.x + 10.0) < 0.1 }
        assertEquals(10.0, drawn[kerb + 1].x, 0.1)
        assertEquals(20.0, metresBetween(route.drawn.line[kerb], route.drawn.line[kerb + 1]), 0.1)
    }

    @Test
    fun onlyTheDrawingChanges() {
        val town = wideCrossroads()
        val route = town.graph().plan(town["west"], town["east"], { _, _ -> 40.0 })!!

        assertEquals(listOf(town["west"], town["M"], town["east"]), route.line.map { town.graph().nearestJunction(it) })
        assertEquals(600.0, route.metres, 1.0)
        assertEquals(300.0, route.lights.single().metres, 1.0)
        assertEquals(240.0, route.seconds, 2.0)
    }

    @Test
    fun theRunnerFollowedOnTheMiddleOfTheStreet_isShownWhereTheyAre() {
        val town = wideCrossroads()
        val route = town.graph().plan(town["west"], town["east"], { _, _ -> 40.0 })!!
        val drawn = route.drawn.line
        val kerb = drawn.first { abs(it.local().x + 10.0) < 0.1 } // where the runner waits for the light

        val follower = RouteFollower(route)
        follower.onPosition(0, route.line.first(), 5.0)
        follower.onPosition(100_000, kerb, 5.0)
        assertEquals(290.0, follower.metres, 0.5)
        assertEquals(drawn.takeWhile { it != kerb }.plus(kerb).metres(), route.drawnMetres(follower.metres), 0.5)
        assertEquals(drawn.metres(), route.drawnMetres(route.metres), 0.5)
    }

    @Test
    fun theRouteIsDrawnOnTheSideTheRunnerTakes() {
        // From the west, turning south at M: the west street cannot be crossed there, and the road going south only at
        // its light, so the runner keeps to the south side of the west street, then the west side of the road.
        val town = Town().apply {
            junction("west", -300.0, 0.0)
            junction("M", 0.0, 0.0)
            junction("east", 300.0, 0.0)
            junction("south", 0.0, -300.0)
            street("west", "M", StreetKind.MAIN, mapOf("M" to CrossingRule.Impossible), offset = 5.0)
            street("M", "east", StreetKind.QUIET, offset = 3.0)
            street("M", "south", StreetKind.MAIN, mapOf("M" to CrossingRule.AtLight("light")), offset = 10.0)
        }
        val route = town.graph().plan(town["west"], town["south"], { _, _ -> 40.0 })!!
        val drawn = route.drawn.line.map { it.local() }

        assertTrue(route.lights.isEmpty())
        assertEquals(-5.0, drawn[1].y, 0.1) // the kerb at M, south of the west street
        assertEquals(-10.0, drawn[1].x, 0.1) // and west of the road
        assertTrue(drawn.drop(1).dropLast(1).all { it.x <= -9.9 && it.y <= -4.9 })
    }

    /**
     * A road drawn twice, crossed by a small street at its light: southbound 5 m west of x = 0, northbound 5 m east,
     * each with its pavement 7 m outside it. The middle of the road is not a pavement.
     */
    private fun roadDrawnTwice(median: Boolean) = Town().apply {
        junction("west", -300.0, 0.0)
        junction("A", -5.0, 0.0)
        junction("B", 5.0, 0.0)
        junction("east", 300.0, 0.0)
        junction("A north", -5.0, 300.0)
        junction("A south", -5.0, -300.0)
        junction("B north", 5.0, 300.0)
        junction("B south", 5.0, -300.0)
        junction("north east", 300.0, 300.0)
        street("west", "A", StreetKind.QUIET, offset = 3.0)
        street("B north", "north east", StreetKind.QUIET, offset = 3.0) // where the route ends at a kerb
        street("A", "B", StreetKind.QUIET, offset = 3.0)
        street("B", "east", StreetKind.QUIET, offset = 3.0)
        val light = CrossingRule.AtLight("light")
        // Looking along each, from north to south and from south to north, the other one is on its left.
        val middle = if (median) Median(right = false, offset = 5.0) else null
        street("A north", "A", StreetKind.MAIN, mapOf("A" to light), 7.0, middle)
        street("A", "A south", StreetKind.MAIN, mapOf("A" to light), 7.0, middle)
        street("B south", "B", StreetKind.MAIN, mapOf("B" to light), 7.0, middle)
        street("B", "B north", StreetKind.MAIN, mapOf("B" to light), 7.0, middle)
    }

    @Test
    fun theMiddleOfARoadDrawnTwice_isNotWalkedAlong() {
        // Without it, the runner would cross one half of the road and go north between the two.
        val unknown = roadDrawnTwice(median = false)
        val between = unknown.graph().plan(unknown["west"], unknown["B north"], { _, _ -> 40.0 })!!
        assertTrue(between.drawn.line.map { it.local() }.any { it.y > 10 && it.x < 5 })

        val town = roadDrawnTwice(median = true)
        val route = town.graph().plan(town["west"], town["B north"], { _, _ -> 40.0 })!!
        val north = route.drawn.line.map { it.local() }.filter { it.y > 10 }
        assertTrue(north.isNotEmpty() && north.all { it.x > 11.9 }) // on the pavement east of the road
        assertEquals(listOf("light"), route.lights.map { it.lightId }) // both halves at once
    }

    @Test
    fun aRunnerBesideARoadDrawnTwice_isOnItsPavement_notInItsMiddle() {
        val graph = roadDrawnTwice(median = true).graph()
        val street = graph.streets.indexOfFirst { it.from == graph.nearestJunction(GeoPoint(36.03, 129.36).moved(Vec(-5.0, 300.0))) }
        assertEquals(1, graph.cornersBeside(street, atStart = true).size)
        assertEquals(1, graph.cornersBeside(street, atStart = false).size)
    }
}
