package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

private const val SPEED = 3.0

class RunPlannerTest {
    private fun point(x: Double, y: Double) =
        GeoPoint(destination(36.03, 129.36, 0.0, y).first, destination(36.03, 129.36, 90.0, x).second)

    private val west = point(-300.0, 0.0)
    private val middle = point(0.0, 0.0)
    private val east = point(300.0, 0.0)

    /** From west to east, where a road going north and south is crossed at a light. */
    private val planner = run {
        val junctions = listOf(west, middle, east, point(0.0, 300.0), point(0.0, -300.0))
        val streets = listOf(0 to 1, 1 to 2, 1 to 3, 1 to 4).map { (a, b) ->
            val atMiddle = if (b >= 3) CrossingRule.AtLight("light") else CrossingRule.Free
            Street(a, b, StreetKind.PATH, atMiddle, CrossingRule.Free, listOf(junctions[a], junctions[b]))
        }
        RunPlanner(StreetGraph(junctions, streets))
    }

    private fun route(start: GeoPoint, vararg points: GeoPoint, course: Double? = null, waits: LightWaits) =
        (planner.plan(RunRequest(start, points.toList(), course), 0, SPEED, waits) as RunPlan.Found).route

    @Test
    fun eachPart_startsWhenTheOneBeforeEnds() {
        val arrivals = mutableListOf<Double>()
        val route = route(west, east, west) { _, ms -> arrivals += ms / 1000.0; 40.0 }

        assertEquals(1200.0, route.metres, 10.0)
        assertEquals(2, route.lights.size)
        assertEquals(300.0, route.lights[0].metres, 5.0)
        assertEquals(900.0, route.lights[1].metres, 8.0)
        assertEquals(480.0, route.seconds, 4.0)
        // The way back meets the light after 300 s of running and 40 s of waiting.
        assertTrue(arrivals.any { it in 336.0..344.0 })
    }

    @Test
    fun theRunStartsFromTheStreetWhereTheRunnerIs() {
        val start = point(-100.0, 20.0) // beside the middle of the street
        val route = route(start, east) { _, _ -> 0.0 }
        assertEquals(420.0, route.metres, 5.0)
        assertEquals(120.0, route.lights.single().metres, 5.0)
        assertEquals(start, route.line.first())
        assertEquals(route.metres, route.line.metres(), 1.0)
    }

    @Test
    fun aRunnerIsNotTurnedBack_forAFewSeconds() {
        // Around a block, starting 10 m closer to one end: it is as good to go on.
        val corners = listOf(point(0.0, 0.0), point(200.0, 0.0), point(200.0, 200.0), point(100.0, 200.0), point(0.0, 200.0))
        val block = RunPlanner(
            StreetGraph(
                corners,
                corners.indices.map {
                    val next = (it + 1) % 5
                    Street(it, next, StreetKind.PATH, CrossingRule.Free, CrossingRule.Free, listOf(corners[it], corners[next]))
                }
            )
        )
        fun firstTurn(course: Double?): GeoPoint {
            val request = RunRequest(point(90.0, 0.0), listOf(point(100.0, 200.0)), course)
            return (block.plan(request, 0, SPEED) { _, _ -> 0.0 } as RunPlan.Found).route.line[2]
        }
        assertEquals(corners[1], firstTurn(course = 90.0))
        assertEquals(corners[0], firstTurn(course = 270.0))
    }

    @Test
    fun aPointNextToALight_doesNotMakeTheRunnerWaitTwice() {
        val route = route(west, middle, east) { _, _ -> 40.0 }
        assertEquals(600.0, route.metres, 5.0)
        assertEquals(1, route.lights.size)
    }

    @Test
    fun aPointFarFromAnyStreet_isRefused() {
        val request = RunRequest(west, listOf(point(5000.0, 0.0)))
        assertEquals(RunPlan.OffTheMap, planner.plan(request, 0, SPEED) { _, _ -> 0.0 })
    }

    /** The same streets, where one walks 3 m from the middle of the small ones and 10 m from the middle of the road. */
    private val withPavements = run {
        val junctions = listOf(west, middle, east, point(0.0, 300.0), point(0.0, -300.0))
        val streets = listOf(0 to 1, 1 to 2, 1 to 3, 1 to 4).map { (a, b) ->
            val road = b >= 3
            Street(
                a, b, if (road) StreetKind.MAIN else StreetKind.QUIET,
                if (road) CrossingRule.AtLight("light") else CrossingRule.Free, CrossingRule.Free,
                listOf(junctions[a], junctions[b]), offset = if (road) 10.0 else 3.0
            )
        }
        RunPlanner(StreetGraph(junctions, streets))
    }

    @Test
    fun theWayToTheFirstCorner_isOnItsSideOfTheStreet() {
        val start = point(-100.0, 20.0)
        val plan = withPavements.plan(RunRequest(start, listOf(east)), 0, SPEED) { _, _ -> 0.0 } as RunPlan.Found
        val drawn = plan.route.drawn.line
        val local = drawn.map { offset(middle, it) }

        assertEquals(start, drawn[0])
        // Beside the runner on the pavement, then along it to the kerb of the junction, by the road.
        assertEquals(-100.0, local[1].x, 0.1)
        assertEquals(3.0, abs(local[1].y), 0.1)
        assertEquals(-10.0, local[2].x, 0.1)
        assertEquals(local[1].y, local[2].y, 0.1)
        // The route itself is measured along the middle of the streets, as before.
        assertEquals(420.0, plan.route.metres, 5.0)
        assertEquals(120.0, plan.route.lights.single().metres, 5.0)
        assertEquals(drawn.metres(), plan.route.drawnMetres(plan.route.metres), 0.5)
    }

    @Test
    fun aSavedRoute_isTheLineShown_withTheLightsOfThePlan() {
        val start = point(-100.0, 20.0)
        val route = (withPavements.plan(RunRequest(start, listOf(east)), 0, SPEED) { _, _ -> 40.0 } as RunPlan.Found).route
        val saved = route.toSaved()

        assertEquals(route.drawn.line, saved.line)
        assertEquals(saved.line.metres(), saved.metres, 0.1)
        assertEquals(listOf("light"), saved.lights.map { it.lightId })
        // Where the line shown crosses the road, beside the junction, not where the middle of the streets does.
        val place = offset(middle, saved.line.cutAt(saved.lights.single().metres).first.last())
        assertEquals(0.0, place.x, 1.0)
        assertEquals(3.0, abs(place.y), 1.0)
        // Run again, it waits there as planned.
        val timed = timed(saved, 0, SPEED) { _, _ -> 40.0 }
        assertEquals(route.waitSeconds, timed.waitSeconds, 0.01)
        assertTrue(timed.lights.all { it.known })
    }
}
