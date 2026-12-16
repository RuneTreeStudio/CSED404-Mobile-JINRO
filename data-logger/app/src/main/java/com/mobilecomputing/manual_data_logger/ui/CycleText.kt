package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.Observation
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import java.util.Locale
import kotlin.math.roundToInt

const val CYCLE_WARNING = "Estimation : regardez le feu avant de traverser."
const val NO_CYCLES = "Aucun cycle reçu du cloud : synchronisez-les dans les Réglages."

/**
 * What to say of a light without a cycle.
 *
 * @param logged the user logged it on this phone
 * @param downloaded the phone has the cycles of the cloud
 */
fun lightToLogText(logged: Boolean, downloaded: Boolean): String = when {
    !downloaded -> NO_CYCLES
    logged -> "Relevé sur ce téléphone, mais pas encore dans les cycles du cloud. Envoyez vos logs : le calcul est fait chaque nuit."
    else -> "Pas encore relevé. Traversez-le au vert ou notez ses couleurs, puis envoyez vos logs."
}

private const val PRECISE_MARGIN_S = 5.0

/** How much to believe a countdown. */
enum class Trust { HIGH, MEDIUM, LOW }

val Forecast.Known.trust: Trust
    get() = when {
        reliability >= 0.7 -> Trust.HIGH
        reliability >= 0.4 -> Trust.MEDIUM
        else -> Trust.LOW
    }

fun percent(share: Double) = "${(share.coerceAtMost(0.99) * 100).roundToInt()} %"

/** What fits in a marker. */
fun Forecast.markerText(): String = when (this) {
    is Forecast.Unknown -> "?"
    is Forecast.Known ->
        if (trust == Trust.HIGH && margin <= PRECISE_MARGIN_S) "$secondsLeft" else "~$secondsLeft"
}

/** Why there is no countdown, if there is none. */
fun Forecast.status(): String? = when (this) {
    is Forecast.Unknown -> "Cycle encore inconnu"
    is Forecast.Known -> null
}

fun CyclePattern.summary(): String =
    if (isSettled) {
        val green = "${greenLength.seconds.roundToInt()} s ± ${greenLength.margin.roundToInt()}"
        "Cycle de $cycleSeconds s, dont $green de vert (${if (greenMeasured) "mesuré" else "estimé"})"
    } else {
        "Cycle probable : " + options.take(3).joinToString { "${it.seconds} s (${percent(it.probability)})" }
    }

/** When the pattern was seen, and on how many logs it rests, everyone's included. */
fun CyclePattern.origin(): String = (windows.map { it.label() } + logCount()).joinToString(" · ")

fun CyclePattern.logCount(): String = "$logs relevé${if (logs > 1) "s" else ""} au total"

fun TimeWindow.label(): String {
    val days = when (day) {
        DayKind.WEEKDAY -> "Semaine"
        DayKind.SATURDAY -> "Samedi"
        DayKind.SUNDAY -> "Dimanche"
    }
    val start = clock(from)
    val end = clock(to)
    return if (start == end) "$days $start" else "$days $start–$end"
}

private fun clock(secondOfDay: Int) =
    String.format(Locale.FRANCE, "%02d:%02d", secondOfDay / 3600, secondOfDay / 60 % 60)

/** The chart only has the logs of this phone. */
fun CycleChart.legend(): String =
    "Hachures : incertain" + if (readings.isEmpty()) "" else " · Vos relevés : touchez un point"

private fun CycleChart.approx() = if (greenMeasured) "" else "~"

fun CycleChart.redLabel(): String = "rouge ${approx()}${redSeconds.roundToInt()} s"

fun CycleChart.greenLabel(): String = "vert ${approx()}${greenSeconds.roundToInt()} s"

/** The chart in words, for screen readers. */
fun CycleChart.description(): String {
    val about = if (greenMeasured) "" else "environ "
    val logs = readings.size
    return "Cycle de $cycleSeconds s : rouge $about${redSeconds.roundToInt()} s, puis vert $about" +
        "${greenSeconds.roundToInt()} s." +
        if (logs == 0) "" else " $logs relevé${if (logs > 1) "s" else ""} sur $visits passage${if (visits > 1) "s" else ""}."
}

/** Visits left out of the chart, if any. */
fun CycleChart.hiddenNote(): String? = when (hiddenVisits) {
    0 -> null
    1 -> "+1 passage plus ancien (voir la liste)"
    else -> "+$hiddenVisits passages plus anciens (voir la liste)"
}

/** One log in a line, worded as in the list. */
fun Observation.detail(): String {
    val what = when (this) {
        is Observation.SetOff -> "Déduit · Parti après ${(atMs - sinceMs) / 1000} s d'attente"
        is Observation.Green -> "Déduit · Traversée sans attendre"
        is Observation.Seen -> {
            val colour = if (isRed) "Rouge" else "Vert"
            when {
                countdown != null -> "Saisi · $colour, compteur $countdown s"
                changed -> "Saisi · $colour, juste après le ${if (isRed) "vert" else "rouge"}"
                else -> "Saisi · $colour"
            }
        }
    }
    return "${formatDateTime(atMs)} · $what"
}

/** @param names the names of the lights that turn green next, as "Feu n° 3" */
fun nextGreenDetail(names: List<String>): String =
    if (names.size == 1) "${names.single()} passe au vert ici : celui-ci doit être rouge avant."
    else "${names.joinToString(" et ")} passent au vert ici : celui-ci doit être rouge avant."
