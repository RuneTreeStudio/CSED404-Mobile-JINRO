package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.Observation
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import java.util.Locale
import kotlin.math.roundToInt

val CYCLE_WARNING: String
    get() = tr("Estimate: look at the light before crossing.", "Estimation : regardez le feu avant de traverser.")
val NO_CYCLES: String
    get() = tr(
        "No cycles received from the cloud: sync them in Settings.",
        "Aucun cycle reçu du cloud : synchronisez-les dans les Réglages."
    )

/**
 * What to say of a light without a cycle.
 *
 * @param logged the user logged it on this phone
 * @param downloaded the phone has the cycles of the cloud
 */
fun lightToLogText(logged: Boolean, downloaded: Boolean): String = when {
    !downloaded -> NO_CYCLES
    logged -> tr(
        "Logged on this phone, but not yet in the cloud's cycles. Send your logs: they are computed every night.",
        "Relevé sur ce téléphone, mais pas encore dans les cycles du cloud. Envoyez vos logs : le calcul est fait chaque nuit."
    )
    else -> tr(
        "Not logged yet. Cross it on green or log its colours, then send your logs.",
        "Pas encore relevé. Traversez-le au vert ou notez ses couleurs, puis envoyez vos logs."
    )
}


/** How much to believe a countdown. */
enum class Trust { HIGH, MEDIUM, LOW }

val Forecast.Known.trust: Trust
    get() = when {
        reliability >= 0.7 -> Trust.HIGH
        reliability >= 0.4 -> Trust.MEDIUM
        else -> Trust.LOW
    }

fun percent(share: Double): String {
    val n = (share.coerceAtMost(0.99) * 100).roundToInt()
    return tr("$n%", "$n\u00A0%")
}

/** What fits in a marker. How much to trust it is told by how pale the marker is. */
fun Forecast.markerText(): String = when (this) {
    is Forecast.Unknown -> "?"
    is Forecast.Known -> "$secondsLeft"
}

/** Why there is no countdown, if there is none. */
fun Forecast.status(): String? = when (this) {
    is Forecast.Unknown -> tr("Cycle not known yet", "Cycle encore inconnu")
    is Forecast.Known -> null
}

fun CyclePattern.summary(): String =
    if (isSettled) {
        val green = "${greenLength.seconds.roundToInt()}\u00A0s ±\u00A0${greenLength.margin.roundToInt()}"
        val how = if (greenMeasured) tr("measured", "mesuré") else tr("estimated", "estimé")
        tr(
            "$cycleSeconds\u00A0s cycle with $green of green ($how)",
            "Cycle de $cycleSeconds\u00A0s, dont $green de vert ($how)"
        )
    } else {
        tr("Likely cycle: ", "Cycle probable : ") +
            options.take(3).joinToString { "${it.seconds}\u00A0s (${percent(it.probability)})" }
    }

/** When the pattern was seen, and on how many logs it rests, everyone's included. */
fun CyclePattern.origin(): String = (windows.map { it.label() } + logCount()).joinToString(" · ")

fun CyclePattern.logCount(): String = count(logs, tr("log in total", "relevé au total"), tr("logs in total", "relevés au total"))

fun TimeWindow.label(): String {
    val days = when (day) {
        DayKind.WEEKDAY -> tr("Weekdays", "Semaine")
        DayKind.SATURDAY -> tr("Saturday", "Samedi")
        DayKind.SUNDAY -> tr("Sunday", "Dimanche")
    }
    val start = clock(from)
    val end = clock(to)
    return if (start == end) "$days $start" else "$days $start–$end"
}

private fun clock(secondOfDay: Int) =
    String.format(Locale.ROOT, "%02d:%02d", secondOfDay / 3600, secondOfDay / 60 % 60)

/** The chart only has the logs of this phone. */
fun CycleChart.legend(): String =
    tr("Hatched: uncertain", "Hachures : incertain") +
        if (readings.isEmpty()) "" else tr(" · Your logs: tap a dot", " · Vos relevés : touchez un point")

private fun CycleChart.approx() = if (greenMeasured) "" else "~"

fun CycleChart.redLabel(): String = tr("red", "rouge") + " ${approx()}${redSeconds.roundToInt()} s"

fun CycleChart.greenLabel(): String = tr("green", "vert") + " ${approx()}${greenSeconds.roundToInt()} s"

/** The chart in words, for screen readers. */
fun CycleChart.description(): String {
    val about = if (greenMeasured) "" else tr("about ", "environ ")
    val red = "$about${redSeconds.roundToInt()} s"
    val green = "$about${greenSeconds.roundToInt()} s"
    val logs = readings.size
    return tr(
        "$cycleSeconds s cycle: red $red, then green $green.",
        "Cycle de $cycleSeconds s : rouge $red, puis vert $green."
    ) +
        if (logs == 0) "" else {
            " " + count(logs, tr("log", "relevé"), tr("logs", "relevés")) + tr(" over ", " sur ") +
                count(visits, tr("visit", "passage"), tr("visits", "passages")) + "."
        }
}

/** Visits left out of the chart, if any. */
fun CycleChart.hiddenNote(): String? = when (hiddenVisits) {
    0 -> null
    1 -> tr("+1 older visit (see the list)", "+1 passage plus ancien (voir la liste)")
    else -> tr("+$hiddenVisits older visits (see the list)", "+$hiddenVisits passages plus anciens (voir la liste)")
}

/** One log in a line, worded as in the list. */
fun Observation.detail(): String {
    val what = when (this) {
        is Observation.SetOff -> {
            val wait = (atMs - sinceMs) / 1000
            "${inferred()} · " + tr("Left after a $wait s wait", "Parti après $wait s d'attente")
        }
        is Observation.Green -> "${inferred()} · " + tr("Crossed without waiting", "Traversée sans attendre")
        is Observation.Seen -> {
            val seen = "${tapped()} · ${colourName(isRed)}"
            when {
                countdown != null -> seen + tr(", countdown $countdown s", ", compteur $countdown s")
                changed -> seen + tr(", just after the ", ", juste après le ") + colourName(!isRed).lowercase()
                else -> seen
            }
        }
    }
    return "${formatDateTime(atMs)} · $what"
}

/** @param names the names of the lights that turn green next, as "Light #3" */
fun nextGreenDetail(names: List<String>): String {
    val who = names.joinToString(tr(" and ", " et "))
    return when {
        names.size == 1 -> tr(
            "$who turns green here: this one must be red before.",
            "$who passe au vert ici : celui-ci doit être rouge avant."
        )
        else -> tr(
            "$who turn green here: this one must be red before.",
            "$who passent au vert ici : celui-ci doit être rouge avant."
        )
    }
}
