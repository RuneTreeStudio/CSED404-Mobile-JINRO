package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.routing.RoutingConfig
import com.mobilecomputing.manual_data_logger.routing.RunPace
import com.mobilecomputing.manual_data_logger.routing.StopKind
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/*
 * The pace of a run over its time, for its panel. Laid out here without Android types; PacePanel draws it. Positions are
 * shares of the chart's width and height, from its top left corner. Time runs from left to right, pauses left out. The
 * pace reads as runners know it, faster higher up; every stop falls to a floor under the paces, after a gap, so that
 * each one shows as a drop.
 */

const val PACE_TOP = 0.04 // where the fastest pace is drawn
const val PACE_BOTTOM = 0.76 // and the slowest
const val PACE_FLOOR = 0.96 // where every stop is drawn

private val TIME_STEPS_MIN = listOf(1, 2, 5, 10, 15, 30, 60)
private const val MAX_TIME_TICKS = 6
private val PACE_STEPS_S = listOf(60, 120, 300, 600)
private const val MAX_PACE_TICKS = 4
private const val FAST_SHARE = 0.05 // a pace faster than all but this share is drawn at the top, as fast as it goes
private const val SLOW_SHARE = 0.95 // and one slower than this share at the bottom of the paces

data class ChartPoint(val x: Double, val y: Double)

/** A mark on an axis: [at] is a share of the width for time, of the height for pace. */
data class Tick(val at: Double, val label: String)

/** A stretch of time, from [from] to [to] across the width: a stop, or a wait to leave ([StopKind.START]). */
data class Band(val from: Double, val to: Double, val kind: StopKind)

/** The paces at the top and the bottom of their part of the chart, in seconds per km, both whole minutes. */
data class PaceRange(val fastS: Int, val slowS: Int)

/**
 * @property lines one per stretch without a pause or a gap of GPS
 * @property bands the waits to leave first, then the stops; a stop during a wait to leave is not drawn again
 * @property cuts where the pauses were cut out of the time
 */
class PaceChart(
    val lines: List<List<ChartPoint>>,
    val bands: List<Band>,
    val cuts: List<Double>,
    val timeTicks: List<Tick>,
    val paceTicks: List<Tick>
)

fun paceChart(pace: RunPace): PaceChart {
    val trace = pace.trace
    val durationMs = maxOf(trace.durationMs, trace.samples.lastOrNull()?.ms ?: 0L, 1L).toDouble()
    fun x(ms: Long) = (ms / durationMs).coerceIn(0.0, 1.0)
    val range = paceRange(pace)
    val lines = pace.stretches.map { stretch -> stretch.map { ChartPoint(x(it.ms), paceY(it.speed, range)) } }
    val waits = trace.startWaits.map { Band(x(it.first), x(it.last), StopKind.START) }
    val stops = pace.stops.filter { it.kind != StopKind.START }.map { Band(x(it.fromMs), x(it.toMs), it.kind) }
    return PaceChart(
        lines = lines,
        bands = waits + stops,
        cuts = trace.cuts.map(::x),
        timeTicks = timeTicks(durationMs.toLong()),
        paceTicks = range?.let(::paceTicks).orEmpty()
    )
}

/** Null if the runner never moved. A few paces faster or slower than the rest do not stretch the scale. */
fun paceRange(pace: RunPace): PaceRange? {
    val paces = pace.stretches.flatten()
        .filter { it.speed >= RoutingConfig.MIN_MOVING_SPEED }
        .map { 1000 / it.speed }
        .sorted()
    if (paces.isEmpty()) return null
    fun share(q: Double) = paces[((paces.size - 1) * q).roundToInt()]
    val slowest = ceil(1000 / RoutingConfig.MIN_MOVING_SPEED / 60).toInt() * 60
    val fast = (floor(share(FAST_SHARE) / 60).toInt() * 60).coerceIn(60, slowest - 60)
    val slow = (ceil(share(SLOW_SHARE) / 60).toInt() * 60).coerceIn(fast + 60, slowest)
    return PaceRange(fast, slow)
}

/** How high a speed is drawn: a stop on the floor, a pace beyond the range at its edge. */
fun paceY(speed: Double, range: PaceRange?): Double {
    if (range == null || speed < RoutingConfig.MIN_MOVING_SPEED) return PACE_FLOOR
    return paceAt((1000 / speed).coerceIn(range.fastS.toDouble(), range.slowS.toDouble()), range)
}

private fun paceAt(secondsPerKm: Double, range: PaceRange): Double =
    PACE_TOP + (secondsPerKm - range.fastS) / (range.slowS - range.fastS) * (PACE_BOTTOM - PACE_TOP)

/** From 0, every 1, 2, 5, 10… minutes, at most [MAX_TIME_TICKS]. */
fun timeTicks(durationMs: Long): List<Tick> {
    val minutes = durationMs / 60_000.0
    val step = TIME_STEPS_MIN.firstOrNull { minutes / it < MAX_TIME_TICKS } ?: TIME_STEPS_MIN.last()
    return (0..(minutes / step).toInt()).map { Tick(it * step / minutes.coerceAtLeast(1e-9), minuteTick(it * step)) }
        .filter { it.at <= 1.0 }
}

/** Whole minutes per km, from the fastest, at most [MAX_PACE_TICKS]. */
fun paceTicks(range: PaceRange): List<Tick> {
    val span = range.slowS - range.fastS
    val step = PACE_STEPS_S.firstOrNull { span / it < MAX_PACE_TICKS } ?: PACE_STEPS_S.last()
    return (range.fastS..range.slowS step step).map { Tick(paceAt(it.toDouble(), range), paceTick(it)) }
}
