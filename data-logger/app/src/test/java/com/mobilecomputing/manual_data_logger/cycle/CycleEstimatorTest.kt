package com.mobilecomputing.manual_data_logger.cycle

import com.mobilecomputing.manual_data_logger.sensing.latLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** One entry of tools/cycle_cases.txt: logs, and what tools/estimate_cycles.py makes of them. */
private class Case(val name: String) {
    val lights = mutableListOf<LightLogs>()
    var cycle = 0
    var confidence = 0.0
    val timings = mutableMapOf<String, Pair<Double, Double>>()
}

private fun readCases(file: File): List<Case> {
    val cases = mutableListOf<Case>()
    fun add(observation: Observation) {
        val lights = cases.last().lights
        lights += lights.removeAt(lights.lastIndex).let { it.copy(observations = it.observations + observation) }
    }
    for (row in file.readLines().map { it.split('\t') }) when (row[0]) {
        "case" -> cases += Case(row[1])
        "light" -> {
            val (latitude, longitude) = latLon(row[2].toDouble(), row[3].toDouble())
            cases.last().lights += LightLogs(row[1], latitude, longitude, row[4].toDouble(), emptyList())
        }
        "SET_OFF" -> add(Observation.SetOff(row[1].toLong(), row[2].toLong()))
        "GREEN" -> add(Observation.Green(row[1].toLong()))
        "TAP" -> add(
            Observation.Seen(row[1].toLong(), row[2] == "red", row[3].toIntOrNull(), row[4] == "changed")
        )
        "cycle" -> cases.last().apply { cycle = row[1].toInt(); confidence = row[2].toDouble() }
        "timing" -> cases.last().timings[row[1]] = row[2].toDouble() to row[3].toDouble()
    }
    return cases
}

class CycleEstimatorTest {
    @Test
    fun givesTheSameEstimatesAsThePythonScript() {
        val cases = readCases(File("../tools/cycle_cases.txt"))
        assertTrue(cases.size >= 7)
        for (case in cases) {
            val first = case.lights.first().observations.first()
            val prior = CycleConfig.commonCycles(Period.of(LightTime(first.atMs).secondOfDay))
            val scores = CycleEstimator.score(case.lights, prior)
            assertEquals(case.name, case.cycle, scores.best)
            assertEquals(case.name, case.confidence, scores.confidence, 0.001)
            for ((id, timing) in CycleEstimator.timings(case.lights, scores.best, scores.sameStartEveryDay)) {
                val (start, green) = case.timings.getValue(id)
                assertEquals(case.name, start, timing.start.seconds, 1.0)
                assertEquals(case.name, green, timing.length.seconds, 1.0)
            }
        }
    }

    /**
     * Prints the patterns found in real logs as `CYCLE` lines, and how well each departure was foreseen as
     * `CYCLE error` lines. Write the logs with `tools/estimate_cycles.py --export`, outside the repo since
     * they are location data, and set `JINRO_CYCLE_LOGS` to the file.
     */
    @Test
    fun realLogs() {
        val path = System.getenv("JINRO_CYCLE_LOGS")
        assumeTrue("JINRO_CYCLE_LOGS is not set", !path.isNullOrBlank())
        for (case in readCases(File(path!!))) {
            val began = System.nanoTime()
            val found = PatternFinder.find(case.lights)
            println("CYCLE took ${(System.nanoTime() - began) / 1_000_000} ms")
            for ((id, cycle) in found) for (pattern in cycle.patterns) println(
                "CYCLE $id ${if (pattern.isSettled) "settled" else "open"} ${pattern.windows} logs ${pattern.logs} " +
                    pattern.options.joinToString { "${it.seconds} s %.2f".format(it.probability) } +
                    " start ${pattern.greenStart} green ${pattern.greenLength} same start %.2f".format(pattern.sameStartEveryDay)
            )
            printErrors(case.lights, found)
        }
    }

    /**
     * Foresees each departure from the logs before its wait, as SignalGuru was evaluated (MobiSys 2011): its
     * mean error was 0.66 s at lights like these. `live` is what the app would have shown then. `known` is
     * with the cycle found in the end, after another departure: how well one tells when the next one is.
     */
    private fun printErrors(lights: List<LightLogs>, found: Map<String, LightCycle>) {
        val live = mutableListOf<Double>()
        val known = mutableListOf<Double>()
        for (light in lights) for (departure in light.observations.filterIsInstance<Observation.SetOff>()) {
            val before = lights.map { l -> l.copy(observations = l.observations.filter { it.atMs < departure.sinceMs }) }
            val own = before.first { it.lightId == light.lightId }
            if (own.observations.isEmpty()) continue
            fun error(start: Double, cycle: Int): Double {
                val expected = start + CycleConfig.DELAY_MEAN_S
                return (LightTime(departure.atMs).secondOfDay - expected + cycle / 2.0).mod(cycle.toDouble()) - cycle / 2.0
            }

            val shown = PatternFinder.find(before).getValue(light.lightId).at(departure.atMs) as? Forecast.Known
            val now = shown?.let { error(it.pattern.greenStart.seconds, it.pattern.cycleSeconds) }
            val cycle = found.getValue(light.lightId).patterns.firstOrNull { it.isSettled }?.cycleSeconds
            val later = cycle?.takeIf { own.observations.any { it is Observation.SetOff } }?.let {
                val timing = CycleEstimator.timings(listOf(own), it, CycleConfig.P_UNCHANGED).getValue(light.lightId)
                error(timing.start.seconds, it)
            }
            now?.let(live::add)
            later?.let(known::add)
            println("CYCLE error ${light.lightId} at ${departure.atMs}: live ${now.signed()}, known ${later.signed()}")
        }
        println("CYCLE error mean: live ${live.meanSize()}, known ${known.meanSize()}")
    }

    private fun Double?.signed() = if (this == null) "-" else "%+.1f s".format(this)

    private fun List<Double>.meanSize() = "%.2f s over $size".format(map { abs(it) }.average())
}
