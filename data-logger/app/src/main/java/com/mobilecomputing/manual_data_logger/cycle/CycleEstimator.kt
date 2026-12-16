package com.mobilecomputing.manual_data_logger.cycle

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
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

/**
 * @property day the latest day of logs, which [start] is about
 * @property next the light or lights of the intersection that turn green next
 */
class Timing(val day: Long, val start: Estimate, val length: Estimate, val next: NextGreen? = null)

/** Seconds, five times in a hundred below [low], half below [middle], five above [high]. */
data class Spread(val low: Double, val middle: Double, val high: Double)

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

    /**
     * The timing of each light of one intersection, by light id.
     *
     * Their greens take turns, so each has to end before the next one starts. Unless someone taps it, nothing
     * else shows when a green ends. SignalGuru measures its phases the same way (MobiSys 2011).
     */
    fun timings(lights: List<LightLogs>, cycle: Int, sameStartEveryDay: Double): Map<String, Timing> {
        val phases = lights.map { LightFit(it, cycle).phase(sameStartEveryDay) }
        val own = lights.indices.associate { i ->
            val limits = (phases - phases[i]).map { next ->
                val sameClock = if (next.day == phases[i].day) 1.0 else sameStartEveryDay
                phases[i].limitedBy(next, sameClock)
            }
            lights[i].lightId to phases[i].timing { green ->
                limits.fold(1.0) { chance, limit -> chance * limit(green) }
            }
        }
        return own.mapValues { (id, timing) ->
            Timing(timing.day, timing.start, timing.length, nextGreen(id, own, cycle, sameStartEveryDay))
        }
    }

    /** How long after the light turns green people set off, or tap: the same delays as the scoring. */
    val setOffDelay: Spread by lazy {
        val step = 0.01
        val delays = generateSequence(CycleConfig.DELAY_MIN_S) { it + step }.takeWhile { it <= CycleConfig.DELAY_MAX_S }.toList()
        val weights = delays.map { delayWeight(it) }
        val total = weights.sum()
        var sum = 0.0
        val reached = weights.map { sum += it / total; sum }
        fun quantile(share: Double) = delays[reached.indexOfFirst { it >= share }]
        Spread(quantile(0.05), quantile(0.5), quantile(0.95))
    }

    /** From the middles of the starts. Only for showing it: the limits above weigh every possible start. */
    private fun nextGreen(id: String, timings: Map<String, Timing>, cycle: Int, sameStartEveryDay: Double): NextGreen? {
        val mine = timings.getValue(id)
        val inTurn = timings.filterKeys { it != id }
            .filterValues { it.day == mine.day || sameStartEveryDay >= 0.5 }
            .mapValues { (_, other) -> other to (other.start.seconds - mine.start.seconds).mod(cycle.toDouble()) }
            .filterValues { (_, gap) -> gap > CycleConfig.TOGETHER_S && gap < cycle - CycleConfig.TOGETHER_S }
        val first = inTurn.values.minOfOrNull { it.second } ?: return null
        val together = inTurn.filterValues { it.second <= first + CycleConfig.TOGETHER_S }
        val margin = together.values.maxOf { hypot(mine.start.margin, it.first.start.margin) }
        return NextGreen(together.keys.sorted(), Estimate(first, margin))
    }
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

    fun phase(sameStartEveryDay: Double) = Phase(
        day = days.lastKey(),
        cycle = cycle,
        weights = greens.mapValues { (green, p) ->
            val scores = scores(green)
            val others = scores.dropLast(1).sumOf { it.logMean() }
            val same = scores.total()
            DoubleArray(cycle) { start ->
                sameStartEveryDay * exp(ln(p) + same[start] - logSameStart) +
                    (1 - sameStartEveryDay) * exp(ln(p) + others + scores.last()[start] - logSeparateStarts)
            }
        }
    )
}

/** @property weights by green length, the probability of each second the green may start on [day] */
private class Phase(val day: Long, private val cycle: Int, private val weights: Map<Int, DoubleArray>) {
    private val starts = DoubleArray(cycle) { start -> weights.values.sumOf { it[start] } }

    /**
     * How likely a green of each length is to be over when the [next] light's starts.
     *
     * @param sameClock how likely both starts are to hold on the same day
     */
    fun limitedBy(next: Phase, sameClock: Double): (Int) -> Double {
        val total = starts.sum() * next.starts.sum()
        val apart = DoubleArray(cycle) { gap ->
            starts.indices.sumOf { starts[it] * next.starts[(it + gap) % cycle] } / total
        }
        val inTurn = CycleConfig.TOGETHER_S + 1 until cycle - CycleConfig.TOGETHER_S
        return { green ->
            val clash = inTurn.sumOf { gap -> if (gap < green + CycleConfig.CLEARANCE_S) apart[gap] else 0.0 }
            1 - sameClock * (1 - CycleConfig.P_OVERLAP) * clash
        }
    }

    /** @param chanceToLast how likely a green of each length is, besides what the light's own logs say */
    fun timing(chanceToLast: (Int) -> Double): Timing {
        val byStart = DoubleArray(cycle)
        val byLength = DoubleArray(weights.keys.max() + 1)
        for ((green, weight) in weights) {
            val chance = chanceToLast(green)
            for (start in 0 until cycle) {
                byStart[start] += weight[start] * chance
                byLength[green] += weight[start] * chance
            }
        }
        // Starts go round in a circle: unroll it around the likeliest one before taking the middle.
        val top = byStart.indices.maxBy { byStart[it] }
        val half = cycle / 2
        val around = middle(DoubleArray(cycle) { byStart[(top - half + it).mod(cycle)] })
        return Timing(
            day = day,
            start = around.copy(seconds = (around.seconds + top - half).mod(cycle.toDouble())),
            length = middle(byLength)
        )
    }
}

/** Seconds since the last green started; slightly negative just before one. */
private fun sinceStart(atMs: Long, start: Double, cycle: Int): Double {
    val elapsed = (LightTime(atMs).secondOfDay - start).mod(cycle.toDouble())
    return if (elapsed >= cycle + CycleConfig.DELAY_MIN_S) elapsed - cycle else elapsed
}

private const val ROUNDING_S = 0.001 // so that rounding does not settle a tie

private fun likelihood(observation: Observation, cycle: Int, start: Int, green: Int): Double {
    val elapsed = sinceStart(observation.atMs, start.toDouble(), cycle)
    val isGreen = elapsed >= 0 && elapsed < green
    val right = 1 - CycleConfig.P_OUTLIER
    val anyTime = CycleConfig.P_OUTLIER / cycle
    return when (observation) {
        is Observation.SetOff -> {
            val redSeen = (observation.atMs - observation.sinceMs) / 1000.0 - elapsed - CycleConfig.ARRIVAL_S
            val fits = if (redSeen <= cycle - green + ROUNDING_S) 1.0 else CycleConfig.P_MISSED_GREEN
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

/** How likely each green length is for a crossing this long, before looking at the logs. */
private fun greenLengths(crossingLength: Double, cycle: Int): Map<Int, Double> {
    val usual = CycleConfig.GREEN_BASE_S + CycleConfig.GREEN_PER_METRE_S * crossingLength
    val weights = (CycleConfig.MIN_GREEN_S until cycle - 5).associateWith { green ->
        if (green < usual) exp((green - usual) / CycleConfig.SHORTER_FALLOFF_S)
        else exp((usual - green) / CycleConfig.LONGER_FALLOFF_S)
    }
    val total = weights.values.sum()
    return weights.mapValues { it.value / total }.filterValues { it > 1e-5 }
}

/** The middle of a distribution, and how far below and above it 90% of it lies. */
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
    return Estimate(median.toDouble(), below = (median - reaching(0.05)).toDouble(), above = (reaching(0.95) - median).toDouble())
}

private fun List<DoubleArray>.total(): DoubleArray =
    if (size == 1) first() else DoubleArray(first().size) { i -> sumOf { it[i] } }

private fun DoubleArray.logSum(): Double {
    val top = max()
    return top + ln(sumOf { exp(it - top) })
}

private fun DoubleArray.logMean(): Double = logSum() - ln(size.toDouble())

private fun logSum(a: Double, b: Double): Double = doubleArrayOf(a, b).logSum()
