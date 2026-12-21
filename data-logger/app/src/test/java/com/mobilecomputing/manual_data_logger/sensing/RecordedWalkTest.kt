package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * Replays a session recorded by [SessionRecorder] through the engine and prints the crossings it
 * infers (`REPLAY` lines in the test report), to compare before and after changing [SensingConfig].
 *
 * Recordings are location traces, so they stay out of the repo: set `JINRO_SESSION` to the path of
 * a session CSV. Skipped without it. Pass `--rerun` too, since Gradle does not notice it changing.
 * Crossings whose signal was confirmed in the app are not marked in the map data; list their ids in
 * `JINRO_CONFIRMED`, separated by commas. Set `JINRO_MODES` to also print each change of what the session is about.
 *
 * Recordings without `screen` rows are older than the pocket detection, and replayed as in the hand.
 * Those without the gyroscope only have GPS to follow the user when the phone is in the hand.
 */
class RecordedWalkTest {
    @Test
    fun replay() {
        val path = System.getenv("JINRO_SESSION")
        assumeTrue("JINRO_SESSION is not set", !path.isNullOrBlank())
        val rows = File(path!!).readLines().filterNot { it.startsWith("#") }.map { it.split(',') }
        // Fixes are the only rows with both clocks; the one delivered fastest gives their offset.
        val fixes = rows.filter { it[0] == "fix" && it.size >= 12 }
        assertTrue("no fixes in $path", fixes.isNotEmpty())
        val wallOffset = fixes.minOf { it[2].toLong() - it[1].toLong() }
        // How fast the phone's clock was, as the app saves in GPS time. Recordings from before that do not say.
        val phoneFast = fixes.mapNotNull { row -> row.getOrNull(12)?.toLongOrNull()?.let { row[2].toLong() - it } }
            .sorted().let { it.getOrElse(it.size / 2) { 0 } }

        val confirmed = System.getenv("JINRO_CONFIRMED").orEmpty().split(',')
        val crossings = pohangCrossings().map {
            if (it.id in confirmed) it.copy(signal = SignalStatus.CONFIRMED) else it
        }
        val printModes = !System.getenv("JINRO_MODES").isNullOrBlank()
        var lastMode = ""
        val crossed = mutableListOf<Crossed>()
        val engine = SensingEngine { crossed += it }.apply {
            setCrossings(crossings)
            setScreenOn(true)
            setDeclination(-8.7f) // in Pohang
        }
        rows.forEachIndexed { i, row ->
            when (row[0]) {
                "screen" -> engine.setScreenOn(row[2] == "1")
                "accel" -> if (row.size >= 3) engine.onAccelerometer(row[1].toLong(), row[2].toFloat())
                "compass" -> if (row.size >= 4) {
                    engine.onCompass(row[1].toLong(), row[2].toFloat(), row[3].toFloat())
                    // Older recordings only have the compass, which comes close in an upright pocket.
                    (row.getOrElse(4) { row[2] }).toFloatOrNull()?.let {
                        engine.onYaw(row[1].toLong(), it, row.getOrNull(5)?.toFloatOrNull(), row.getOrNull(6) != "0")
                    }
                    // The service reads the compass before each fix, and once a second on its own.
                    if (rows.getOrNull(i + 1)?.get(0) != "fix") engine.refresh(row[1].toLong())
                }
                "fix" -> if (row.size >= 12) engine.onFix(
                    Fix(
                        elapsedMs = row[1].toLong(),
                        latitude = row[3].toDouble(),
                        longitude = row[4].toDouble(),
                        accuracy = row[5].toFloat(),
                        speed = row[6].toFloatOrNull(),
                        course = row[7].toFloatOrNull(),
                        courseAccuracy = row[8].toFloatOrNull()
                    ),
                    nowMs = row[2].toLong() - wallOffset
                ).let { state ->
                    val mode = when (val m = state.mode) {
                        is Mode.Detecting -> when (val match = m.match) {
                            is Match.Matched -> "at ${match.candidate.crossing.id}"
                            is Match.Ambiguous -> "ambiguous: " + match.candidates.joinToString { it.crossing.id }
                            Match.None -> "near"
                        }
                        is Mode.Predicting -> "heading to ${m.crossing.id}"
                        else -> m::class.simpleName.orEmpty()
                    }
                    if (printModes && mode != lastMode) {
                        val at = Instant.ofEpochMilli(row[2].toLong() - phoneFast).atZone(ZoneId.of("Asia/Seoul"))
                        println("REPLAY MODE %tT %s".format(at, mode))
                    }
                    lastMode = mode
                }
            }
        }

        engine.finish()

        crossed.sortedBy { it.startedMs }.forEach {
            val setOff = Instant.ofEpochMilli(it.startedMs + wallOffset - phoneFast).atZone(ZoneId.of("Asia/Seoul"))
            println(
                "REPLAY %tF %<tT %s %s wait %d s, confidence %.2f".format(
                    setOff, it.crossing.id, it.direction, it.waitMs / 1000, it.confidence
                )
            )
        }
        println("REPLAY ${crossed.size} crossings inferred")
    }
}
