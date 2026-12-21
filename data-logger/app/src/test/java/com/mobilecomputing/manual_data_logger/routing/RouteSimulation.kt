package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

private const val RUNS = 200
private const val SPEED = 3.0 // 5 min 33 s per kilometre
private const val DAY_MS = 86_400_000.0

/**
 * Runs through the real streets of Pohang, with made-up lights: the true waits are known, so what planning saves can be
 * measured. It proves nothing about real lights. The results are written to app/build/reports/route-simulation.md.
 */
class RouteSimulation {
    private val graph = File("src/main/assets/pohang_streets.tsv").useLines { StreetGraph.parseTsv(it) }
    private val crossings = File("src/main/assets/pohang_crossings.tsv").useLines { Crossing.parseTsv(it) }
    private val planner = RoutePlanner(graph)
    private val report = StringBuilder()

    private class Trip(val from: Int, val to: Int, val departureMs: Long, val truth: Map<String, SimulatedLight>, val seed: Long)

    /** What really happened. */
    private class Outcome(val metres: Double, val wait: Double, val lights: Int, val stops: Int, val main: Double)

    /** 2 to 4 km as the crow flies, where there are lights. */
    private val trips: List<Trip> = run {
        val random = Random(404)
        val lit = graph.streets.filter { it.crossingFrom is CrossingRule.AtLight }.map { it.from }.distinct()
        val lights = List(10) { inventLights(crossings, random) }
        generateSequence { lit[random.nextInt(lit.size)] to lit[random.nextInt(lit.size)] }
            .filter { (a, b) -> metresBetween(graph.junctions[a], graph.junctions[b]) in 2_000.0..4_000.0 }
            .map { (a, b) -> Trip(a, b, (random.nextDouble() * DAY_MS).toLong(), lights[random.nextInt(lights.size)], random.nextLong()) }
            .filter { planner.shortest(graph.cornersOf(it.from), it.to, 0, SPEED, { _, _ -> null }) != null }
            .take(RUNS).toList()
    }

    /**
     * Follows a route at the runner's [speed], waiting at the true lights. After each stop they lose [startup] seconds
     * setting off, counted in the wait.
     */
    private fun run(route: Route, trip: Trip, speed: Double, startup: Double = 0.0): Outcome {
        val truth = WithStartup(SimulatedWaits(trip.truth), startup)
        var waited = 0.0
        var stops = 0
        for (light in route.lights) {
            val wait = truth.secondsAt(light.lightId, trip.departureMs + ((light.metres / speed + waited) * 1000).toLong())!!
            waited += wait
            if (wait > 0) stops++
        }
        return Outcome(route.metres, waited, route.lights.size, stops, mainMetres(route.corners))
    }

    /** Plans again after each light, from the pace and the time it really is. */
    private fun runAdapting(
        trip: Trip, believed: LightWaits, speed: Double, preferences: Preferences, startup: Double = 0.0
    ): Outcome {
        val truth = WithStartup(SimulatedWaits(trip.truth), startup)
        var corners: Iterable<Int> = graph.cornersOf(trip.from)
        var metres = 0.0
        var seconds = 0.0
        var waited = 0.0
        var lights = 0
        var stops = 0
        var main = 0.0
        var crossed: LightStop? = null
        while (true) {
            val now = trip.departureMs + (seconds * 1000).toLong()
            val route = planner.plan(corners, trip.to, now, if (metres == 0.0) SPEED else speed, believed, preferences, crossed)!!
            val light = route.lights.firstOrNull()
            if (light == null) {
                return Outcome(metres + route.metres, waited, lights, stops, main + mainMetres(route.corners))
            }
            seconds += light.metres / speed
            val wait = truth.secondsAt(light.lightId, trip.departureMs + (seconds * 1000).toLong())!!
            seconds += wait
            waited += wait
            metres += light.metres
            lights++
            if (wait > 0) stops++
            main += mainMetres(route.corners.subList(0, route.corners.indexOf(light.corner) + 1))
            corners = listOf(light.corner)
            crossed = light
        }
    }

    private fun mainMetres(corners: List<Int>) = corners.zipWithNext().sumOf { (a, b) ->
        val arc = graph.arcsFrom(a).filter { it.to == b }.minBy { it.metres }
        if (arc.street?.kind == StreetKind.MAIN) arc.metres else 0.0
    }

    private fun blind(trip: Trip) =
        planner.shortest(graph.cornersOf(trip.from), trip.to, trip.departureMs, SPEED, { _, _ -> null })!!

    private fun planned(trip: Trip, believed: LightWaits, preferences: Preferences = Preferences()) =
        planner.plan(graph.cornersOf(trip.from), trip.to, trip.departureMs, SPEED, believed, preferences)!!

    /** The runner's real pace: the planned one, give or take [error]. */
    private fun pace(trip: Trip, error: Double) = SPEED * (1 + error * Random(trip.seed).nextGaussian())

    private fun row(name: String, outcome: (Trip) -> Outcome): Double {
        val all = trips.map(outcome)
        val wait = all.map { it.wait }.average()
        report.appendLine(
            "| %s | %.0f s | %.1f | %.1f | %.2f km | %.0f%% |".format(
                java.util.Locale.ROOT, name, wait, all.map { it.stops }.average(), all.map { it.lights }.average(),
                all.map { it.metres }.average() / 1000, 100 * all.sumOf { it.main } / all.sumOf { it.metres }
            )
        )
        return wait
    }

    private fun table(title: String) {
        report.appendLine("\n### $title\n")
        report.appendLine("| Route | Wait | Stops | Lights | Length | Along main roads |")
        report.appendLine("| --- | --- | --- | --- | --- | --- |")
    }

    @Test
    fun planningWithTheCycles_waitsLess() {
        report.appendLine("$RUNS runs, averages")

        table("When the runner keeps the pace")
        val shortest = row("Shortest") { run(blind(it), it, SPEED) }
        val avoiding = row("Lights avoided, cycles unknown") { run(planned(it, { _, _ -> null }), it, SPEED) }
        val known = row("Planned with the cycles") { run(planned(it, SimulatedWaits(it.truth)), it, SPEED) }
        for (weight in listOf(1.0, 4.0)) {
            row("Same, a second of waiting counts as ${weight.toInt()} instead of 2") {
                run(planned(it, SimulatedWaits(it.truth), Preferences(waitWeight = weight)), it, SPEED)
            }
        }

        table("When the real pace differs from the planned one")
        for (error in listOf(0.02, 0.05, 0.1)) {
            val percent = (error * 100).toInt()
            row("±$percent%, plan kept") { run(planned(it, SimulatedWaits(it.truth)), it, pace(it, error)) }
            row("±$percent%, planned again after each light") {
                runAdapting(it, SimulatedWaits(it.truth), pace(it, error), Preferences())
            }
        }

        table("When the runner takes 2 s to set off after each stop")
        val startup = RoutingConfig.STARTUP_S
        row("Planned without the delay") { run(planned(it, SimulatedWaits(it.truth)), it, SPEED, startup) }
        row("Planned with it") { run(planned(it, WithStartup(SimulatedWaits(it.truth), startup)), it, SPEED, startup) }
        row("Without it, planned again after each light") {
            runAdapting(it, SimulatedWaits(it.truth), SPEED, Preferences(), startup)
        }
        row("With it, planned again after each light") {
            runAdapting(it, WithStartup(SimulatedWaits(it.truth), startup), SPEED, Preferences(), startup)
        }

        table("When the runner waits for the best moment to leave (wait at the start included)")
        row("Leaving at once") { run(planned(it, SimulatedWaits(it.truth)), it, SPEED) }
        for ((name, overCycle) in listOf("Leaving at the best moment in a minute" to false, "Leaving at the best moment in a cycle" to true)) {
            row(name) { trip ->
                val cycle = { route: Route -> route.lights.mapNotNull { trip.truth[it.lightId]?.cycle }.maxOrNull() }
                val (departureMs, route) = Departure.best(trip.departureMs, { ms ->
                    planner.plan(graph.cornersOf(trip.from), trip.to, ms, SPEED, SimulatedWaits(trip.truth), Preferences())
                }, { if (overCycle) cycle(it) else null }) { it }!!
                val later = Trip(trip.from, trip.to, departureMs, trip.truth, trip.seed)
                run(route, later, SPEED).let { Outcome(it.metres, it.wait + (departureMs - trip.departureMs) / 1000.0, it.lights, it.stops, it.main) }
            }
        }

        table("When the runner picks the best time in a window, doing something else meanwhile (wait at the start not counted)")
        for (minutes in listOf(5, 30, 240)) {
            var slowestMs = 0L
            row("Best time within $minutes min") { trip ->
                val waits = SimulatedWaits(trip.truth)
                val started = System.nanoTime()
                val (departureMs, route) = Departure.within(trip.departureMs, trip.departureMs + minutes * 60_000L, { ms ->
                    planner.plan(graph.cornersOf(trip.from), trip.to, ms, SPEED, waits, Preferences())
                }, { route, ms -> timed(route, ms, SPEED, waits) }) { it }.first()
                slowestMs = maxOf(slowestMs, (System.nanoTime() - started) / 1_000_000)
                run(route!!, Trip(trip.from, trip.to, departureMs, trip.truth, trip.seed), SPEED)
            }
            report.appendLine("<!-- slowest search within $minutes min: $slowestMs ms -->")
        }

        table("When only some lights are known (planned again after each light)")
        for (share in listOf(0.25, 0.5, 0.75, 1.0)) {
            row("${(share * 100).toInt()}% of the lights") { trip ->
                val random = Random(trip.seed)
                runAdapting(trip, SimulatedWaits(trip.truth.filter { random.nextDouble() < share }), SPEED, Preferences())
            }
        }

        table("When the cycles are shifted (planned again after each light)")
        for (shift in listOf(3.0, 10.0, 30.0)) {
            row("±${shift.toInt()} s") { trip ->
                val random = Random(trip.seed)
                val believed = trip.truth.mapValues { (_, l) -> l.copy(greenStart = l.greenStart + shift * random.nextGaussian()) }
                runAdapting(trip, SimulatedWaits(believed), SPEED, Preferences())
            }
        }

        val start = System.nanoTime()
        trips.forEach { planned(it, SimulatedWaits(it.truth)) }
        report.appendLine("\nOne plan takes ${(System.nanoTime() - start) / 1_000_000 / trips.size} ms on this computer.")

        File("build/reports/route-simulation.md").apply { parentFile?.mkdirs() }.writeText(report.toString())
        assertTrue(known < avoiding && avoiding < shortest)
    }
}
