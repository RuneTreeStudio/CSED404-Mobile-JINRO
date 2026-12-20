package com.mobilecomputing.manual_data_logger.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

private const val MIN_PACE_M = 100.0 // over less, the average pace means nothing

/** e.g. "4:07", "25:00" or "1:02:05" */
fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val (hours, minutes, seconds) = Triple(total / 3600, total / 60 % 60, total % 60)
    val tail = seconds.toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$tail" else "$minutes:$tail"
}

/** The distance of a run under way, e.g. "0,85 km" or "4,23 km". */
fun formatKm(metres: Double): String = "%.2f km".format(Locale.FRANCE, metres / 1_000)

/** The average pace of a run, e.g. "5:57 /km". Null while it is too short to say. */
fun averagePace(metres: Double, ms: Long): String? =
    if (metres < MIN_PACE_M || ms <= 0) null else formatPace((ms / metres).roundToInt())

/** e.g. "4,2 km · 25:00 · 5:57 /km" */
fun runSummary(metres: Double, ms: Long): String =
    listOfNotNull(formatDistance(metres), formatDuration(ms), averagePace(metres, ms)).joinToString(" · ")

/** What a run is called until the user names it, e.g. "Course du 20 déc. à 07:30". */
fun defaultRunName(epochMs: Long, zone: TimeZone = TimeZone.getDefault()): String =
    "Course du ${shortDate(epochMs, zone)} à ${SimpleDateFormat("HH:mm", Locale.FRANCE).apply { timeZone = zone }.format(Date(epochMs))}"

/** e.g. "20 déc." */
fun shortDate(epochMs: Long, zone: TimeZone = TimeZone.getDefault()): String =
    SimpleDateFormat("d MMM", Locale.FRANCE).apply { timeZone = zone }.format(Date(epochMs))

/** Under the name of a saved run, e.g. "4,2 km · 3 feux · 20 déc." */
fun savedRunDetail(metres: Double, lights: Int?, createdAt: Long, zone: TimeZone = TimeZone.getDefault()): String {
    val count = when (lights) {
        null -> null
        0 -> "aucun feu"
        1 -> "1 feu"
        else -> "$lights feux"
    }
    return listOfNotNull(formatDistance(metres), count, shortDate(createdAt, zone)).joinToString(" · ")
}
