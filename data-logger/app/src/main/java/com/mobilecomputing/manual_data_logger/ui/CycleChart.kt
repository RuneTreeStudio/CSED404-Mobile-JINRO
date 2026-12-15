package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CycleConfig
import com.mobilecomputing.manual_data_logger.cycle.CycleEstimator
import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.LightTime
import com.mobilecomputing.manual_data_logger.cycle.Observation
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/*
 * One cycle of a light with its logs folded onto it, for the map's panel. No Android types, so it is tested
 * on the JVM. Every position is in seconds from the chart's left edge, which falls just after a green ends:
 * the whole red comes first, where the waits are.
 */

private const val EDGE_S = 3.0 // between a zone of doubt and the edge
private const val MAX_LINES = 6
private const val FADED_BELOW = 0.5 // how likely starts are to repeat on other days, below which those days are faded
private const val COUNTDOWN_Z = 1.645 // 90 % of a normal distribution

enum class ZoneKind { RED, GREEN, UNSURE }

/** Part of the cycle: sure to be red or green, or around a change. */
data class Zone(val from: Double, val to: Double, val kind: ZoneKind)

/** @property observed some log saw this change happen; otherwise it is only estimated */
data class ChangeLine(val x: Double, val toGreen: Boolean, val observed: Boolean)

sealed interface Mark {
    /** A colour seen at one moment. */
    data class Point(val x: Double, val isRed: Boolean) : Mark

    /** A colour seen from [from] on, for [length] seconds. It may go past the right edge and on from the left. */
    data class Stretch(val from: Double, val length: Double, val isRed: Boolean) : Mark

    /** A change, likeliest at [x], nine times out of ten between [low] and [high]. These may lie past an edge. */
    data class Change(val x: Double, val low: Double, val high: Double, val toGreen: Boolean) : Mark
}

/**
 * One log as it is drawn.
 *
 * @property line counted from the top, newest visit first
 * @property faded from a day whose greens may not start at the same seconds
 */
data class ChartReading(val observation: Observation, val marks: List<Mark>, val line: Int, val faded: Boolean) {
    val tapped: Boolean get() = observation is Observation.Seen
}

/** Where the next light of the intersection turns green, if that falls in the chart. */
data class NextFlag(val x: Double, val lightIds: List<String>)

/**
 * @property windowStart seconds after the green starts, at the left edge
 * @property visitStarts the first line of each visit shown
 * @property hiddenVisits older visits left out for room
 */
data class CycleChart(
    val cycleSeconds: Int,
    val greenStartOfDay: Double,
    val windowStart: Double,
    val greenSeconds: Double,
    val greenMeasured: Boolean,
    val zones: List<Zone>,
    val changes: List<ChangeLine>,
    val readings: List<ChartReading>,
    val lines: Int,
    val visitStarts: List<Int>,
    val hiddenVisits: Int,
    val next: NextFlag?
) {
    val greenStartX: Double get() = cycleSeconds - windowStart
    val greenEndX: Double get() = greenStartX + greenSeconds
    val redSeconds: Double get() = cycleSeconds - greenSeconds
    val visits: Int get() = visitStarts.size

    /** Where [epochMs] falls in the chart. */
    fun x(epochMs: Long): Double =
        (LightTime(epochMs).secondOfDay - greenStartOfDay - windowStart).mod(cycleSeconds.toDouble())

    /** The reading drawn on [line] closest to [seconds], if one is within [tolerance] seconds. */
    fun readingAt(seconds: Double, line: Int, tolerance: Double): ChartReading? = readings
        .filter { it.line == line }
        .map { it to it.extents(cycleSeconds.toDouble()).minOf { span -> span.distanceTo(seconds) } }
        .filter { it.second <= tolerance }
        .minByOrNull { it.second }
        ?.first
}

/** The chart of a pattern. */
fun cycleChart(pattern: CyclePattern): CycleChart {
    val cycle = pattern.cycleSeconds.toDouble()
    val green = pattern.greenLength.seconds
    val startMargin = pattern.greenStart.margin
    val endMargin = hypot(startMargin, pattern.greenLength.margin) // as Forecast.margin
    val windowStart = min(green + endMargin + EDGE_S, cycle - startMargin - EDGE_S).coerceIn(0.0, cycle)
    val start = cycle - windowStart
    val end = start + green

    val zones = buildList {
        add(Zone(0.0, start - startMargin, ZoneKind.RED))
        if (start + startMargin < end - endMargin) {
            add(Zone(start - startMargin, start + startMargin, ZoneKind.UNSURE))
            add(Zone(start + startMargin, end - endMargin, ZoneKind.GREEN))
            add(Zone(end - endMargin, end + endMargin, ZoneKind.UNSURE))
        } else {
            add(Zone(start - startMargin, end + endMargin, ZoneKind.UNSURE))
        }
        add(Zone(end + endMargin, cycle, ZoneKind.RED))
    }.map { it.copy(from = it.from.coerceIn(0.0, cycle), to = it.to.coerceIn(0.0, cycle)) }.filter { it.to > it.from }

    val startSeen = pattern.observations.any {
        it is Observation.SetOff ||
            it is Observation.Seen && (if (it.isRed) it.countdown != null else it.changed)
    }
    val changes = listOf(ChangeLine(start, toGreen = true, observed = startSeen)) +
        listOfNotNull(ChangeLine(end, toGreen = false, observed = pattern.greenMeasured).takeIf { end <= cycle })

    val frame = Frame(cycle, pattern.greenStart.seconds + windowStart)
    val placed = mutableListOf<ChartReading>()
    val visitStarts = mutableListOf<Int>()
    val visits = visits(pattern.observations)
    var lines = 0
    var shown = 0
    for (visit in visits) {
        val faded = pattern.sameStartEveryDay < FADED_BELOW && LightTime(visit.first().atMs).day != pattern.lastDay
        val packed = pack(visit.map { frame.marks(it) }, cycle)
        val used = packed.maxOf { it.second } + 1
        if (shown > 0 && lines + used > MAX_LINES) break
        visitStarts += lines
        visit.zip(packed).forEach { (observation, marksAndLine) ->
            val line = lines + marksAndLine.second
            if (line < MAX_LINES) placed += ChartReading(observation, marksAndLine.first, line, faded)
        }
        lines = min(lines + used, MAX_LINES)
        shown++
    }

    val next = pattern.nextGreen?.let { NextFlag(start + it.after.seconds, it.lightIds) }?.takeIf { it.x <= cycle }

    return CycleChart(
        cycleSeconds = pattern.cycleSeconds,
        greenStartOfDay = pattern.greenStart.seconds,
        windowStart = windowStart,
        greenSeconds = green,
        greenMeasured = pattern.greenMeasured,
        zones = zones,
        changes = changes,
        readings = placed,
        lines = lines,
        visitStarts = visitStarts,
        hiddenVisits = visits.size - shown,
        next = next
    )
}

/** Logs within one stretch of one day, as [com.mobilecomputing.manual_data_logger.cycle.PatternFinder] cuts them. Newest first. */
private fun visits(observations: List<Observation>): List<List<Observation>> {
    val visits = mutableListOf<MutableList<Observation>>()
    for (observation in observations.sortedBy { it.atMs }) {
        val last = visits.lastOrNull()?.last()
        val apart = last == null || observation.atMs - last.atMs > CycleConfig.VISIT_GAP_MS ||
            LightTime(observation.atMs).day != LightTime(last.atMs).day
        if (apart) visits += mutableListOf(observation) else visits.last() += observation
    }
    return visits.reversed()
}

/** @property offset seconds of the day at the left edge, on the light's clock */
private class Frame(private val cycle: Double, private val offset: Double) {
    fun x(epochMs: Long): Double = (LightTime(epochMs).secondOfDay - offset).mod(cycle)

    /** The logs as the estimator reads them. */
    fun marks(observation: Observation): List<Mark> {
        val delay = CycleEstimator.setOffDelay
        // The light changed one delay before the log: likeliest at the middle one.
        fun reacted(atMs: Long, toGreen: Boolean): Mark.Change {
            val x = x(atMs) - delay.middle
            return Mark.Change(x, x - (delay.high - delay.middle), x + (delay.middle - delay.low), toGreen)
        }
        return when (observation) {
            is Observation.SetOff -> {
                val change = reacted(observation.atMs, toGreen = true)
                val waited = (observation.atMs - observation.sinceMs) / 1000.0 - delay.middle
                val length = waited.coerceIn(0.0, cycle)
                listOf(Mark.Stretch((change.x - length).mod(cycle), length, isRed = true), change.wrapped())
            }
            is Observation.Green -> listOf(Mark.Point(x(observation.atMs), isRed = false))
            is Observation.Seen -> {
                val x = x(observation.atMs)
                val countdown = observation.countdown
                when {
                    countdown != null -> {
                        val margin = COUNTDOWN_Z * CycleConfig.COUNTDOWN_SD_S
                        val at = x + countdown
                        listOf(
                            Mark.Stretch(x, min(countdown.toDouble(), cycle), observation.isRed),
                            Mark.Change(at, at - margin, at + margin, toGreen = observation.isRed).wrapped(),
                            Mark.Point(x, observation.isRed)
                        )
                    }
                    observation.changed -> listOf(reacted(observation.atMs, toGreen = !observation.isRed).wrapped())
                    else -> listOf(Mark.Point(x, observation.isRed))
                }
            }
        }
    }

    private fun Mark.Change.wrapped(): Mark.Change {
        val shift = x.mod(cycle) - x
        return copy(x = x + shift, low = low + shift, high = high + shift)
    }
}

/** Puts each log on the first line of its visit where it overlaps nothing. */
private fun pack(readings: List<List<Mark>>, cycle: Double): List<Pair<List<Mark>, Int>> {
    val pad = cycle * 0.03 // marks have a size
    val taken = mutableListOf<MutableList<Span>>()
    return readings.map { marks ->
        val spans = marks.flatMap { it.extents(cycle) }.map { Span(it.from - pad, it.to + pad) }
        val line = taken.indexOfFirst { used -> used.none { a -> spans.any { b -> a.overlaps(b) } } }
            .takeIf { it >= 0 } ?: taken.size.also { taken += mutableListOf<Span>() }
        taken[line] += spans
        marks to line
    }
}

private data class Span(val from: Double, val to: Double) {
    fun overlaps(other: Span) = from < other.to && other.from < to
    fun distanceTo(x: Double) = if (x in from..to) 0.0 else min(abs(x - from), abs(x - to))
}

/** What a mark covers, cut where it goes past an edge. */
private fun Mark.extents(cycle: Double): List<Span> = when (this) {
    is Mark.Point -> listOf(Span(x, x))
    is Mark.Change -> listOf(Span(max(low, 0.0), min(high, cycle)))
    is Mark.Stretch -> if (from + length <= cycle) listOf(Span(from, from + length))
    else listOf(Span(from, cycle), Span(0.0, from + length - cycle))
}

private fun ChartReading.extents(cycle: Double): List<Span> = marks.flatMap { it.extents(cycle) }
