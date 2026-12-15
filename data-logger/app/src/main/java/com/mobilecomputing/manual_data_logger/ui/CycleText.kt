package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import java.util.Locale
import kotlin.math.roundToInt

const val CYCLE_WARNING = "Estimation : regardez le feu avant de traverser."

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
fun Forecast?.markerText(): String = when (this) {
    null -> "…" // being worked out
    is Forecast.Unknown -> "?"
    is Forecast.Known ->
        if (trust == Trust.HIGH && margin <= PRECISE_MARGIN_S) "$secondsLeft" else "~$secondsLeft"
}

/** Why there is no countdown, if there is none. */
fun Forecast?.status(): String? = when (this) {
    null -> "Calcul en cours…"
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

/** When the pattern was seen, and on how many logs it rests. */
fun CyclePattern.origin(): String = (windows.map { it.label() } + logCount()).joinToString(" · ")

fun CyclePattern.logCount(): String = "$logs relevé${if (logs > 1) "s" else ""}"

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
