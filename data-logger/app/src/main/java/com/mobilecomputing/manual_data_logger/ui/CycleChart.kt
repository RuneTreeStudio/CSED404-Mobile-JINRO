package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CycleConfig
import com.mobilecomputing.manual_data_logger.cycle.CycleEstimator
import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.LightTime
import com.mobilecomputing.manual_data_logger.cycle.Observation
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/*
 * One cycle of a light with its logs folded onto it, for the map's panel. No Android types, so it is tested
 * on the JVM. Positions are in seconds from the chart's left edge. The green and the doubt around it are in the
 * middle, at an even scale and over most of the width; the red on either side is squeezed (ChartScale).
 */

private const val FOCUS_SHARE = 0.7 // of the width, for the green and its zones of doubt
private const val MAX_LINES = 6
private const val FADED_BELOW = 0.5 // how likely starts are to repeat on other days, below which those days are faded
private const val COUNTDOWN_Z = 1.645 // 90 % of a normal distribution
private const val PACK_PAD = 0.025 // of the width: marks have a size

/** Sure to be red or green, or around a change, on the side of the colour it may still be. */
enum class ZoneKind { RED, GREEN, RED_UNSURE, GREEN_UNSURE }

/** Part of the cycle. */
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
data class ChartReading(val observation: Observation, val marks: List<Mark>, val line: Int, val faded: Boolean)

/** Where the next light of the intersection turns green, if that falls in the chart. */
data class NextFlag(val x: Double, val lightIds: List<String>)

/**
 * Where each second of the chart falls across its width, from 0 to 1. Between [focusFrom] and [focusTo] the scale is
 * even and takes most of the width. Beyond, the red is squeezed like a logarithm, more towards the edges, which are
 * the middle of the red. The scale does not jump where they meet.
 */
class ChartScale(private val cycle: Double, private val focusFrom: Double, private val focusTo: Double) {
    private val focus = focusTo - focusFrom
    private val share = max(FOCUS_SHARE, focus / cycle)
    private val side = (1 - share) / 2
    private val bendLeft = bend(focusFrom)
    private val bendRight = bend(cycle - focusTo)

    /** How fast the squeeze grows over [red] seconds, so it starts at the scale of the focus. Null: even. */
    private fun bend(red: Double): Double? {
        val target = side * focus / share // k ln(1 + red / k) must reach it, and grows with k towards red
        if (red <= 0 || focus <= 0 || target >= red) return null
        var low = 1e-9
        var high = 1e9
        repeat(200) {
            val k = (low + high) / 2
            if (k * ln(1 + red / k) < target) low = k else high = k
        }
        return (low + high) / 2
    }

    private fun squeeze(away: Double, red: Double, k: Double?): Double =
        if (k == null) side * away / red else side * ln(1 + away / k) / ln(1 + red / k)

    private fun unsqueeze(width: Double, red: Double, k: Double?): Double =
        if (k == null) width / side * red else k * (exp(width / side * ln(1 + red / k)) - 1)

    fun fraction(seconds: Double): Double = when {
        seconds < focusFrom -> side - squeeze(focusFrom - seconds, focusFrom, bendLeft)
        seconds > focusTo -> 1 - side + squeeze(seconds - focusTo, cycle - focusTo, bendRight)
        else -> side + share * (seconds - focusFrom) / focus
    }

    fun seconds(fraction: Double): Double = when {
        fraction < side -> focusFrom - unsqueeze(side - fraction, focusFrom, bendLeft)
        fraction > 1 - side -> focusTo + unsqueeze(fraction - (1 - side), cycle - focusTo, bendRight)
        else -> focusFrom + (fraction - side) / share * focus
    }.coerceIn(0.0, cycle)
}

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
    val scale: ChartScale,
    val zones: List<Zone>,
    val changes: List<ChangeLine>,
    val readings: List<ChartReading>,
    val lines: Int,
    val visitStarts: List<Int>,
    val hiddenVisits: Int,
    val next: NextFlag?
) {
    val greenStartX: Double get() = (-windowStart).mod(cycleSeconds.toDouble())
    val greenEndX: Double get() = greenStartX + greenSeconds
    val redSeconds: Double get() = cycleSeconds - greenSeconds
    val visits: Int get() = visitStarts.size

    /** Where [epochMs] falls in the chart. */
    fun x(epochMs: Long): Double =
        (LightTime(epochMs).secondOfDay - greenStartOfDay - windowStart).mod(cycleSeconds.toDouble())

    /** The reading drawn on [line] closest to [fraction] of the width, if one is within [tolerance] of it. */
    fun readingAt(fraction: Double, line: Int, tolerance: Double): ChartReading? = readings
        .filter { it.line == line }
        .map { it to it.extents(cycleSeconds.toDouble()).minOf { span -> span.across(scale).distanceTo(fraction) } }
        .filter { it.second <= tolerance }
        .minByOrNull { it.second }
        ?.first
}

/** The chart of a pattern. */
fun cycleChart(pattern: CyclePattern): CycleChart {
    val cycle = pattern.cycleSeconds.toDouble()
    val green = pattern.greenLength.seconds
    // How far each change may fall before and after its likeliest second: the zones are not symmetric.
    val early = pattern.greenStart.below
    val late = pattern.greenStart.above
    val endEarly = pattern.greenEnd.below
    val endLate = pattern.greenEnd.above
    // The green and its doubt in the middle, half of the red on either side.
    val focus = min(early + green + endLate, cycle)
    val start = (cycle - focus) / 2 + early
    val end = start + green
    val windowStart = (-start).mod(cycle)
    val scale = ChartScale(cycle, start - early, start - early + focus)

    val zones = listOf(
        Zone(0.0, start - early, ZoneKind.RED),
        Zone(start - early, start, ZoneKind.RED_UNSURE),
        Zone(start, min(start + late, end), ZoneKind.GREEN_UNSURE),
        Zone(start + late, end - endEarly, ZoneKind.GREEN),
        Zone(max(end - endEarly, start + late), end, ZoneKind.GREEN_UNSURE),
        Zone(end, end + endLate, ZoneKind.RED_UNSURE),
        Zone(end + endLate, cycle, ZoneKind.RED)
    ).map { it.copy(from = it.from.coerceIn(0.0, cycle), to = it.to.coerceIn(0.0, cycle)) }.filter { it.to > it.from }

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
        val packed = pack(visit.map { frame.marks(it) }, cycle, scale)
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
        scale = scale,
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

/** Puts each log on the first line of its visit where it overlaps nothing, as drawn. */
private fun pack(readings: List<List<Mark>>, cycle: Double, scale: ChartScale): List<Pair<List<Mark>, Int>> {
    val taken = mutableListOf<MutableList<Span>>()
    return readings.map { marks ->
        val spans = marks.flatMap { it.extents(cycle) }.map { it.across(scale) }
            .map { Span(it.from - PACK_PAD, it.to + PACK_PAD) }
        val line = taken.indexOfFirst { used -> used.none { a -> spans.any { b -> a.overlaps(b) } } }
            .takeIf { it >= 0 } ?: taken.size.also { taken += mutableListOf<Span>() }
        taken[line] += spans
        marks to line
    }
}

private data class Span(val from: Double, val to: Double) {
    fun overlaps(other: Span) = from < other.to && other.from < to
    fun distanceTo(x: Double) = if (x in from..to) 0.0 else min(abs(x - from), abs(x - to))
    fun across(scale: ChartScale) = Span(scale.fraction(from), scale.fraction(to))
}

/** What a mark covers, cut where it goes past an edge. */
private fun Mark.extents(cycle: Double): List<Span> = when (this) {
    is Mark.Point -> listOf(Span(x, x))
    is Mark.Change -> listOf(Span(max(low, 0.0), min(high, cycle)))
    is Mark.Stretch -> if (from + length <= cycle) listOf(Span(from, from + length))
    else listOf(Span(from, cycle), Span(0.0, from + length - cycle))
}

private fun ChartReading.extents(cycle: Double): List<Span> = marks.flatMap { it.extents(cycle) }
