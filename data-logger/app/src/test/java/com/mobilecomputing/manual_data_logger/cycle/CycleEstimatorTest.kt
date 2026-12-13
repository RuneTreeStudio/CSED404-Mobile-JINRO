package com.mobilecomputing.manual_data_logger.cycle

import com.mobilecomputing.manual_data_logger.sensing.latLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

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
            for (light in case.lights) {
                val timing = CycleEstimator.timing(light, scores.best, scores.sameStartEveryDay)
                val (start, green) = case.timings.getValue(light.lightId)
                assertEquals(case.name, start, timing.start.seconds, 1.0)
                assertEquals(case.name, green, timing.length.seconds, 1.0)
            }
        }
    }

    /**
     * Prints the patterns found in real logs, written like cycle_cases.txt, as `CYCLE` lines. They are
     * location data, so they stay out of the repo: set `JINRO_CYCLE_LOGS` to the file.
     */
    @Test
    fun realLogs() {
        val path = System.getenv("JINRO_CYCLE_LOGS")
        assumeTrue("JINRO_CYCLE_LOGS is not set", !path.isNullOrBlank())
        val began = System.nanoTime()
        val found = readCases(File(path!!)).map { PatternFinder.find(it.lights) }
        println("CYCLE took ${(System.nanoTime() - began) / 1_000_000} ms")
        for ((id, cycle) in found.flatMap { it.entries }) for (pattern in cycle.patterns) println(
            "CYCLE $id ${if (pattern.isSettled) "settled" else "open"} ${pattern.windows} logs ${pattern.logs} " +
                pattern.options.joinToString { "${it.seconds} s %.2f".format(it.probability) } +
                " start ${pattern.greenStart} green ${pattern.greenLength} same start %.2f".format(pattern.sameStartEveryDay)
        )
    }
}
