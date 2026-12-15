package com.mobilecomputing.manual_data_logger.cycle

import com.mobilecomputing.manual_data_logger.sensing.LAT0
import com.mobilecomputing.manual_data_logger.sensing.LON0
import com.mobilecomputing.manual_data_logger.sensing.offsetMetres
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * cloud/tests/pattern_cases.txt holds simulated logs and the patterns found in them here, which the Python
 * version (cloud/src/estimator) has to find too. After a change to the estimation, write it again by
 * running this test with `JINRO_WRITE_CASES` set to 1, then bring the Python version in line.
 */
class PatternCasesTest {
    private val evening = SimulatedLight(120, 14, 28, seed = 1)

    private fun cases(): List<Pair<String, List<LightLogs>>> {
        val sunday = evening.visit(6, 19)
        val mornings = SimulatedLight(160, 90, 30, seed = 2)
        val beside = SimulatedLight(120, 70, 28, seed = 6)
        fun twice(light: SimulatedLight, first: Double, second: Double) =
            listOf(light.cross(at(7, 11, first)), light.cross(at(7, 11, second)))
        val north = twice(SimulatedLight(180, 5, 22, seed = 7), 3.9, 36.9)
        val south = twice(SimulatedLight(180, 100, 19, seed = 8), 46.0, 59.2)
        val turns = SimulatedLight(120, 14, 35)
        val firstGreen = at(6, 19) + ((120 - turns.phase(at(6, 19))) * 1000).toLong()
        val taps = (0..2).flatMap {
            val green = firstGreen + it * 120_000L
            listOf(Observation.Seen(green + 800, false, changed = it > 0), Observation.Seen(green + 35_900, true, changed = true))
        }
        val countdowns = listOf(
            evening.cross(at(6, 19, 3.5)),
            Observation.Seen(firstGreen + 12_000, false, countdown = 23),
            Observation.Seen(firstGreen + 430_000, true, countdown = 50),
            Observation.Seen(firstGreen + 600_000, true)
        )
        fun turn(id: String, start: Int, length: Double, east: Double) =
            logs(SimulatedLight(120, start, 22, seed = start.toLong()).visit(6, 19), id, east, length)

        return listOf(
            "one visit" to listOf(logs(sunday)),
            "another plan on another day" to listOf(logs(sunday + mornings.visit(8, 19))),
            "the same starts a week later" to listOf(logs(sunday + evening.visit(13, 19))),
            "other starts a week later" to
                listOf(logs(sunday + SimulatedLight(120, 75, 28, seed = 4).visit(13, 19))),
            "two plans, seen in turn" to
                listOf(logs(sunday + mornings.visit(8, 8) + mornings.visit(9, 8) + evening.visit(13, 19))),
            "a lone log besides a settled pattern" to listOf(logs(sunday + mornings.cross(at(8, 8, 4.0)))),
            "lights around a settled one" to listOf(
                logs(sunday, "known"),
                logs(listOf(beside.cross(at(6, 19, 12.0))), "beside", east = 30.0),
                logs(listOf(beside.cross(at(6, 19, 12.0))), "down the road", east = 300.0),
                logs(listOf(beside.cross(at(6, 19, 12.0))), "far", east = 2_000.0)
            ),
            "unsettled neighbours" to listOf(logs(north, "north"), logs(south, "south", east = 150.0)),
            "a crossroads" to listOf(
                turn("west", 14, 30.0, 0.0), turn("east", 14, 18.0, 25.0),
                turn("north", 78, 18.0, 10.0), turn("south", 107, 24.0, 20.0)
            ),
            "taps on each change" to listOf(logs(taps)),
            "countdowns" to listOf(logs(countdowns))
        )
    }

    private fun Double.text() = "%.6f".format(Locale.ROOT, this)

    private fun format(name: String, lights: List<LightLogs>): List<String> = buildList {
        add("case\t$name")
        for (light in lights) {
            val east = offsetMetres(LAT0, LON0, light.latitude, light.longitude).x
            add("light\t${light.lightId}\t${"%.1f".format(Locale.ROOT, east)}\t${light.crossingLength}")
            for (o in light.observations) add(
                when (o) {
                    is Observation.SetOff -> "SET_OFF\t${o.atMs}\t${o.sinceMs}"
                    is Observation.Green -> "GREEN\t${o.atMs}"
                    is Observation.Seen -> "TAP\t${o.atMs}\t${if (o.isRed) "red" else "green"}\t" +
                        "${o.countdown ?: ""}\t${if (o.changed) "changed" else ""}"
                }
            )
        }
        val found = PatternFinder.find(lights)
        for (light in lights) for (p in found.getValue(light.lightId).patterns) {
            add(
                listOf(
                    "pattern", light.lightId, p.cycleSeconds, p.confidence.text(),
                    p.greenStart.seconds, p.greenStart.margin, p.greenLength.seconds, p.greenLength.margin,
                    p.greenMeasured, p.sameStartEveryDay.text(), p.logs, p.days, p.lastDay, p.lastLogMs,
                    p.windows.joinToString(",") { "${it.day}:${it.from}:${it.to}" },
                    p.options.joinToString(",") { "${it.seconds}:${it.probability.text()}" }
                ).joinToString("\t")
            )
        }
    }

    @Test
    fun patternsHaveNotChanged() {
        val file = File("../../cloud/tests/pattern_cases.txt")
        val found = cases().flatMap { (name, lights) -> format(name, lights) }
        if (System.getenv("JINRO_WRITE_CASES") == "1") file.writeText(found.joinToString("\n", postfix = "\n"))
        assertEquals(file.readLines().joinToString("\n"), found.joinToString("\n"))
    }
}
