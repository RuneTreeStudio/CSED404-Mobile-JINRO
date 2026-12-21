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

/** The distance of a run under way, e.g. "0.85 km" or "4.23 km". */
fun formatKm(metres: Double): String = "%.2f km".format(uiLocale, metres / 1_000)

/** The average pace of a run, e.g. "5:57 /km". Null while it is too short to say. */
fun averagePace(metres: Double, ms: Long): String? =
    if (metres < MIN_PACE_M || ms <= 0) null else formatPace((ms / metres).roundToInt())

/** e.g. "4.2 km · 25:00 · 5:57 /km" */
fun runSummary(metres: Double, ms: Long): String =
    listOfNotNull(formatDistance(metres), formatDuration(ms), averagePace(metres, ms)).joinToString(" · ")

/** Where the routes kept to run again are, recorded or planned. */
fun myRoutesTitle() = tr("My routes", "Mes parcours")

fun routeNameLabel() = tr("Route name", "Nom du parcours")

/** What a run is called until the user names it, e.g. "Run on 20 Dec at 07:30". Saved in the language of the moment. */
fun defaultRunName(epochMs: Long, zone: TimeZone = TimeZone.getDefault()): String {
    val day = shortDate(epochMs, zone)
    val time = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = zone }.format(Date(epochMs))
    return tr("Run on $day at $time", "Course du $day à $time")
}

/** What a planned route is called until the user names it, e.g. "Route planned on 20 Dec at 07:30". */
fun defaultPlannedName(epochMs: Long, zone: TimeZone = TimeZone.getDefault()): String {
    val day = shortDate(epochMs, zone)
    val time = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = zone }.format(Date(epochMs))
    return tr("Route planned on $day at $time", "Parcours prévu le $day à $time")
}

/** e.g. "20 Dec" or "20 déc." */
fun shortDate(epochMs: Long, zone: TimeZone = TimeZone.getDefault()): String =
    SimpleDateFormat("d MMM", uiLocale).apply { timeZone = zone }.format(Date(epochMs))

/** Under the name of a saved run, e.g. "4.2 km · 3 lights · 20 Dec" */
fun savedRunDetail(metres: Double, lights: Int?, createdAt: Long, zone: TimeZone = TimeZone.getDefault()): String {
    val count = when (lights) {
        null -> null
        0 -> tr("no lights", "aucun feu")
        else -> lightCount(lights)
    }
    return listOfNotNull(formatDistance(metres), count, shortDate(createdAt, zone)).joinToString(" · ")
}

/** e.g. "1 light", "3 lights" */
fun lightCount(n: Int): String = count(n, tr("light", "feu"), tr("lights", "feux"))

/** What a run is called in the list of runs: its route, or for one planned and not kept, what it was. */
fun runName(routeName: String?): String = routeName ?: tr("Planned route", "Parcours planifié")

/** Under the name of a run, e.g. "4.2 km · 25:00 · 20 Dec 07:30" */
fun runDetail(metres: Double, durationMs: Long, startedAt: Long, zone: TimeZone = TimeZone.getDefault()): String {
    val time = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = zone }.format(Date(startedAt))
    return listOf(formatDistance(metres), formatDuration(durationMs), "${shortDate(startedAt, zone)} $time").joinToString(" · ")
}

fun runsTitle() = tr("Runs", "Courses")

fun viewPaceLabel() = tr("View pace", "Voir l'allure")

/** e.g. "Past runs (3)" */
fun pastRunsLabel(n: Int) = tr("Past runs ($n)", "Courses passées ($n)")

fun runFinishedTitle() = tr("Run finished", "Course terminée")

fun atLightsLabel() = tr("At lights", "Aux feux")

fun waitingToLeaveLabel() = tr("Waiting to leave", "Attente du départ")

fun otherStopsLabel() = tr("Other stops", "Autres arrêts")

/** The floor of the pace chart, where every stop is drawn. */
fun stoppedLabel() = tr("Stopped", "Arrêt")

/** e.g. "1 stop", "3 stops" */
fun stopCount(n: Int): String = count(n, tr("stop", "arrêt"), tr("stops", "arrêts"))

/** Under the time stopped at lights, e.g. "At lights · 3 stops" */
fun atLightsDetail(stops: Int): String = "${atLightsLabel()} · ${stopCount(stops)}"

/** The other waits of a run, e.g. "Waiting to leave 0:40 · Other stops 0:20". Null if there were none. */
fun otherWaitsText(waitingToLeaveMs: Long, otherStopsMs: Long): String? =
    listOfNotNull(
        waitingToLeaveMs.takeIf { it >= 1_000 }?.let { "${waitingToLeaveLabel()} ${formatDuration(it)}" },
        otherStopsMs.takeIf { it >= 1_000 }?.let { "${otherStopsLabel()} ${formatDuration(it)}" }
    ).joinToString(" · ").ifEmpty { null }

/** On the time axis of the pace chart, e.g. "0", "5 min" */
fun minuteTick(minutes: Int): String = if (minutes == 0) "0" else "$minutes min"

/** On the pace axis, e.g. "5:00 /km" */
fun paceTick(secondsPerKm: Int): String = formatPace(secondsPerKm)

/** What the pace chart shows, for those who cannot see it. */
fun paceDescription(atLightsMs: Long, lightStops: Int, waitingToLeaveMs: Long, otherStopsMs: Long): String =
    listOfNotNull(
        tr("Pace over time", "Allure au fil du temps"),
        "${atLightsLabel()} ${formatDuration(atLightsMs)}, ${stopCount(lightStops)}",
        otherWaitsText(waitingToLeaveMs, otherStopsMs)
    ).joinToString(". ")
