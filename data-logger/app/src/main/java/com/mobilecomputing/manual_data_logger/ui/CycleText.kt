package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import java.util.Locale
import kotlin.math.roundToInt

const val CYCLE_WARNING = "Estimation : regardez le feu avant de traverser."
const val NO_CYCLES = "Aucun cycle reçu du cloud : synchronisez-les dans les Réglages."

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

fun Forecast.headline(): String = when (this) {
    is Forecast.Unknown -> "Cycle encore inconnu"
    is Forecast.Known -> "${if (isGreen) "Vert" else "Rouge"} encore $secondsLeft s (± ${margin.roundToInt()} s)"
}

/** Why the reliability is what it is. */
fun Forecast.Known.reasons(): List<String> = listOf(
    "Cycle de ${pattern.cycleSeconds} s : sûr à ${percent(pattern.confidence)}",
    when {
        contradicted -> "Des relevés plus récents à ces heures le contredisent"
        assumed -> "Supposé valable à toute heure et tous les jours, faute de relevé contraire"
        applies >= 0.9 -> "Relevé à ces heures-ci"
        else -> "Relevé à un autre moment : ${percent(applies)} de chances de valoir maintenant"
    },
    when {
        aligned == 1.0 -> "Départ du vert relevé aujourd'hui"
        pattern.days == 1 -> "Le vert est supposé partir aux mêmes secondes chaque jour : vu un seul jour"
        aligned >= 0.9 -> "Le vert part aux mêmes secondes chaque jour"
        aligned <= 0.1 -> "Le vert ne part pas aux mêmes secondes chaque jour"
        else -> "Le vert part peut-être aux mêmes secondes chaque jour (${percent(aligned)})"
    }
)

/** What to log to know more, if anything is missing. */
fun Forecast.advice(): String? = when {
    this is Forecast.Unknown -> "Pour le trouver, restez 2 ou 3 cycles, notez chaque changement de couleur, puis envoyez vos logs."
    this is Forecast.Known && !pattern.greenMeasured -> "Notez rouge quand le vert se termine pour mesurer sa durée."
    else -> null
}

fun CyclePattern.summary(): String =
    if (isSettled) {
        val green = "${greenLength.seconds.roundToInt()} s ± ${greenLength.margin.roundToInt()}"
        "Cycle de $cycleSeconds s, dont $green de vert (${if (greenMeasured) "mesuré" else "estimé"})"
    } else {
        "Cycle probable : " + options.take(3).joinToString { "${it.seconds} s (${percent(it.probability)})" }
    }

/** When the pattern was seen, and on how many logs it rests. */
fun CyclePattern.origin(): String =
    windows.joinToString(" · ") { it.label() } + " · $logs relevé${if (logs > 1) "s" else ""}"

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
