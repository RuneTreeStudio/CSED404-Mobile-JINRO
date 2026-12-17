package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

    private fun route(start: GeoPoint, vararg points: GeoPoint, loop: Boolean = false, waits: LightWaits) =
        (planner.plan(RunRequest(start, points.toList(), loop), 0, SPEED, waits) as RunPlan.Found).route

    @Test
    fun eachPart_startsWhenTheOneBeforeEnds() {
        val arrivals = mutableListOf<Double>()
        val route = route(west, east, loop = true) { _, ms -> arrivals += ms / 1000.0; 40.0 }

        assertEquals(1200.0, route.metres, 10.0)
        assertEquals(2, route.lights.size)
        assertEquals(300.0, route.lights[0].metres, 5.0)
        assertEquals(900.0, route.lights[1].metres, 8.0)
        assertEquals(480.0, route.seconds, 4.0)
        // The way back meets the light after 300 s of running and 40 s of waiting.
        assertTrue(arrivals.any { it in 336.0..344.0 })
    }

    @Test
    fun theWayToTheFirstJunctionCounts() {
        val start = point(-350.0, 0.0)
        val route = route(start, east) { _, _ -> 0.0 }
        assertEquals(650.0, route.metres, 5.0)
        assertEquals(350.0, route.lights.single().metres, 5.0)
        assertEquals(start, route.line.first())
    }

    @Test
    fun aPointNextToALight_doesNotMakeTheRunnerWaitTwice() {
        val route = route(west, middle, east) { _, _ -> 40.0 }
        assertEquals(600.0, route.metres, 5.0)
        assertEquals(1, route.lights.size)
    }

    @Test
    fun aPointFarFromAnyStreet_isRefused() {
        val request = RunRequest(west, listOf(point(5000.0, 0.0)), loop = false)
        assertEquals(RunPlan.OffTheMap, planner.plan(request, 0, SPEED) { _, _ -> 0.0 })
    }
}
