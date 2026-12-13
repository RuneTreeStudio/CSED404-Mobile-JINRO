package com.mobilecomputing.manual_data_logger.cycle

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** @property cycles the probability of each cycle */
class CycleScores(
    val cycles: Map<Int, Double>,
    /** How well the logs are explained overall, as a logarithm. Compares ways of grouping them. */
    val logEvidence: Double,
    private val sameStart: Map<Int, Double>
) {
    val best: Int = cycles.maxBy { it.value }.key
    val confidence: Double get() = cycles.getValue(best)

    /** How likely greens are to start at the same times every day. */
    val sameStartEveryDay: Double get() = sameStart.getValue(best)
}

/** @property day the latest day of logs, which [start] is about */
class Timing(val day: Long, val start: Estimate, val length: Estimate)

/**
 * Scores every common cycle by how well it explains the logs of one intersection, whose lights share
 * their cycle but not their timing. The same model as tools/estimate_cycles.py.
 */
object CycleEstimator {
    /** @param prior how likely each cycle is before looking at the logs */
    fun score(lights: List<LightLogs>, prior: Map<Int, Double>): CycleScores {
        val joint = prior.mapValues { (cycle, p) ->
            val fits = lights.map { LightFit(it, cycle) }
            val same = fits.sumOf { it.logSameStart } + ln(CycleConfig.P_UNCHANGED)
            val separate = fits.sumOf { it.logSeparateStarts } + ln(1 - CycleConfig.P_UNCHANGED)
            val either = logSum(same, separate)
            (ln(p) + either) to exp(same - either)
        }
        val total = joint.values.map { it.first }.toDoubleArray().logSum()
        return CycleScores(
            cycles = joint.mapValues { exp(it.value.first - total) },
            logEvidence = total,
            sameStart = joint.mapValues { it.value.second }
        )
    }

    fun timing(light: LightLogs, cycle: Int, sameStartEveryDay: Double): Timing =
        LightFit(light, cycle).timing(sameStartEveryDay)
}

/**
 * One light's logs against one cycle, for every green start and length.
 *
 * Only a controller that restarts its cycles at fixed times shows the same starts every day, so both
 * cases are kept: the same start on all days, or one per day.
 */
private class LightFit(light: LightLogs, private val cycle: Int) {
    private val days = light.observations.groupBy { LightTime(it.atMs).day }.toSortedMap()
    private val greens = greenLengths(light.crossingLength, cycle)

    /** By green length, then day: the logarithm of the likelihood for each second the green may start. */
    private fun scores(green: Int): List<DoubleArray> = days.values.map { observations ->
        DoubleArray(cycle) { start ->
            observations.sumOf { ln(likelihood(it, cycle, start, green)) }
        }
    }

    val logSameStart: Double
    val logSeparateStarts: Double

    init {
        val same = DoubleArray(greens.size)
        val separate = DoubleArray(greens.size)
        greens.entries.forEachIndexed { i, (green, p) ->
            val scores = scores(green)
            same[i] = ln(p) + scores.total().logMean()
            separate[i] = ln(p) + scores.sumOf { it.logMean() }
        }
        logSameStart = same.logSum()
        logSeparateStarts = separate.logSum()
    }

    fun timing(sameStartEveryDay: Double): Timing {
        val starts = DoubleArray(cycle)
        val lengths = DoubleArray(greens.keys.max() + 1)
        for ((green, p) in greens) {
            val scores = scores(green)
            val others = scores.dropLast(1).sumOf { it.logMean() }
            val same = scores.total()
            for (start in 0 until cycle) {
                val weight = sameStartEveryDay * exp(ln(p) + same[start] - logSameStart) +
                    (1 - sameStartEveryDay) * exp(ln(p) + others + scores.last()[start] - logSeparateStarts)
                starts[start] += weight
                lengths[green] += weight
            }
        }
        // Starts go round in a circle: unroll it around the likeliest one before taking the middle.
        val top = starts.indices.maxBy { starts[it] }
        val half = cycle / 2
        val around = middle(DoubleArray(cycle) { starts[(top - half + it).mod(cycle)] })
        return Timing(
            day = days.lastKey(),
            start = around.copy(seconds = (around.seconds + top - half).mod(cycle.toDouble())),
            length = middle(lengths)
        )
    }
}

/** Seconds since the last green started; slightly negative just before one. */
private fun sinceStart(atMs: Long, start: Double, cycle: Int): Double {
    val elapsed = (LightTime(atMs).secondOfDay - start).mod(cycle.toDouble())
    return if (elapsed >= cycle + CycleConfig.DELAY_MIN_S) elapsed - cycle else elapsed
}

private fun likelihood(observation: Observation, cycle: Int, start: Int, green: Int): Double {
    val elapsed = sinceStart(observation.atMs, start.toDouble(), cycle)
    val isGreen = elapsed >= 0 && elapsed < green
    val right = 1 - CycleConfig.P_OUTLIER
    val anyTime = CycleConfig.P_OUTLIER / cycle
    return when (observation) {
        is Observation.SetOff -> {
            val redSeen = (observation.atMs - observation.sinceMs) / 1000.0 - elapsed - CycleConfig.ARRIVAL_S
            val fits = if (redSeen <= cycle - green) 1.0 else CycleConfig.P_MISSED_GREEN
            right * fits * delayDensity(elapsed) + anyTime
        }
        // When they arrived says nothing: it depends on the light they came from.
        is Observation.Green -> if (isGreen) right else CycleConfig.P_OUTLIER
        is Observation.Seen -> {
            val matches = isGreen != observation.isRed
            when {
                observation.countdown != null -> {
                    val left = if (observation.isRed) {
                        (start - LightTime(observation.atMs).secondOfDay).mod(cycle.toDouble())
                    } else {
                        green - elapsed
                    }
                    val error = (left - observation.countdown) / CycleConfig.COUNTDOWN_SD_S
                    val density = exp(-error * error / 2) / (CycleConfig.COUNTDOWN_SD_S * sqrt(2 * PI))
                    (if (matches) right * density else 0.0) + anyTime
                }
                observation.changed -> {
                    val sinceChange =
                        if (observation.isRed) sinceStart(observation.atMs, (start + green).toDouble(), cycle)
                        else elapsed
                    right * (CycleConfig.P_AT_CHANGE * delayDensity(sinceChange) +
                        (if (matches) (1 - CycleConfig.P_AT_CHANGE) / cycle else 0.0)) + anyTime
                }
                else -> if (matches) right else CycleConfig.P_OUTLIER
            }
        }
    }
}

private fun delayWeight(delay: Double): Double {
    if (delay < CycleConfig.DELAY_MIN_S || delay > CycleConfig.DELAY_MAX_S) return 0.0
    val z = (delay - CycleConfig.DELAY_MEAN_S) / CycleConfig.DELAY_SD_S
    return exp(-z * z / 2)
}

private val DELAY_TOTAL = (-50 until 200).sumOf { delayWeight(it / 10.0) } / 10

/** How likely people are to set off, or tap, this long after a change. */
private fun delayDensity(delay: Double) = delayWeight(delay) / DELAY_TOTAL

/** Green lengths allowed by the rule, less and less likely outside its range. */
private fun greenLengths(crossingLength: Double, cycle: Int): Map<Int, Double> {
    val low = CycleConfig.GREEN_ENTRY_S + crossingLength / CycleConfig.WALK_SPEED
    val high = CycleConfig.GREEN_ENTRY_S + crossingLength / CycleConfig.SLOW_WALK_SPEED
    val weights = (CycleConfig.MIN_GREEN_S until cycle - 5).associateWith { green ->
        exp(-maxOf(low - green, green - high, 0.0) / CycleConfig.GREEN_FALLOFF_S)
    }
    val total = weights.values.sum()
    return weights.mapValues { it.value / total }.filterValues { it > 1e-5 }
}

/** The middle of a distribution, and a margin that holds 90% of it. */
private fun middle(weights: DoubleArray): Estimate {
    val total = weights.sum()
    fun reaching(share: Double): Int {
        var sum = 0.0
        return weights.indices.firstOrNull {
            sum += weights[it] / total
            sum >= share - 1e-9
        } ?: weights.lastIndex
    }
    val median = reaching(0.5)
    return Estimate(median.toDouble(), max(median - reaching(0.05), reaching(0.95) - median).toDouble())
}

private fun List<DoubleArray>.total(): DoubleArray =
    if (size == 1) first() else DoubleArray(first().size) { i -> sumOf { it[i] } }

private fun DoubleArray.logSum(): Double {
    val top = max()
    return top + ln(sumOf { exp(it - top) })
}

private fun DoubleArray.logMean(): Double = logSum() - ln(size.toDouble())

private fun logSum(a: Double, b: Double): Double = doubleArrayOf(a, b).logSum()
