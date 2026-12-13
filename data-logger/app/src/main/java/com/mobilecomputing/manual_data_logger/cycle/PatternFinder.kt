package com.mobilecomputing.manual_data_logger.cycle

import com.mobilecomputing.manual_data_logger.sensing.offsetMetres
import kotlin.math.exp
import kotlin.math.ln

/**
 * Sorts logs into the patterns they belong to, and estimates each.
 *
 * Lights are assumed not to change plan, so every visit to an intersection joins a pattern, whatever the
 * day and the hour, unless it contradicts them all. Then it starts a new one, and leaves the others as
 * they were.
 */
object PatternFinder {
    fun find(lights: List<LightLogs>): Map<String, LightCycle> {
        val groups = intersections(lights.filter { it.observations.isNotEmpty() })
            .map { intersection -> intersection to patterns(visits(intersection)) }

        return groups.flatMap { (intersection, patterns) ->
            val neighbours = groups
                .filter { (other, _) -> other !== intersection && distance(intersection, other) <= CycleConfig.COORDINATED_M }
                .flatMap { it.second }
            val estimated = patterns.map { it to informed(it, patterns - it, neighbours) }
            intersection.map { light ->
                LightCycle(
                    light.lightId,
                    estimated.mapNotNull { (logs, scores) ->
                        logs.lights.find { it.lightId == light.lightId }?.let { describe(it, logs, scores) }
                    }.sortedByDescending { it.lastLogMs }
                )
            }
        }.associateBy { it.lightId }
    }

    /** Lights close enough to be run by one controller. */
    private fun intersections(lights: List<LightLogs>): List<List<LightLogs>> =
        lights.fold(emptyList()) { groups, light ->
            val (near, others) = groups.partition { distance(it, listOf(light)) <= CycleConfig.SAME_INTERSECTION_M }
            others.plusElement(near.flatten() + light)
        }

    private fun distance(a: List<LightLogs>, b: List<LightLogs>): Double = a.minOf { p ->
        b.minOf { q -> offsetMetres(p.latitude, p.longitude, q.latitude, q.longitude).length }
    }

    /** Logs taken together: one stretch of one day, or several that follow the same pattern. */
    private class Logs(val lights: List<LightLogs>) {
        private val times = lights.flatMap { it.observations }.map { LightTime(it.atMs) }.sortedBy { it.epochMs }
        val windows: List<TimeWindow> = times.groupBy { it.dayKind }.flatMap { (day, moments) ->
            val seconds = moments.map { it.secondOfDay.toInt() }.sorted()
            val breaks = seconds.indices.filter { it == 0 || seconds[it] - seconds[it - 1] > 2 * CycleConfig.WINDOW_MARGIN_S }
            breaks.mapIndexed { i, start ->
                TimeWindow(day, seconds[start], seconds[(breaks.getOrNull(i + 1) ?: seconds.size) - 1])
            }
        }
        val prior = CycleConfig.commonCycles(Period.of(times.first().secondOfDay))
        val scores: CycleScores by lazy { CycleEstimator.score(lights, prior) }

        operator fun plus(other: Logs) = Logs(
            (lights + other.lights).groupBy { it.lightId }.values.map { same ->
                same.first().copy(observations = same.flatMap { it.observations }.sortedBy { it.atMs })
            }
        )

        /** Whether both follow the same pattern, as the logarithm of the odds. */
        fun sameAs(other: Logs): Double =
            (this + other).scores.logEvidence - scores.logEvidence - other.scores.logEvidence +
                ln(CycleConfig.P_UNCHANGED / (1 - CycleConfig.P_UNCHANGED))

        /** How alike their days and hours are, as a logarithm. Tells apart patterns that fit equally well. */
        fun closeness(other: Logs): Double =
            ln(windows.maxOf { mine -> other.windows.maxOf { mine.appliesTo(it) } })
    }

    private fun visits(intersection: List<LightLogs>): List<Logs> {
        val all = intersection.flatMap { light -> light.observations.map { light to it } }.sortedBy { it.second.atMs }
        val visits = mutableListOf(mutableListOf(all.first()))
        all.zipWithNext { before, next ->
            val apart = next.second.atMs - before.second.atMs > CycleConfig.VISIT_GAP_MS ||
                LightTime(next.second.atMs).day != LightTime(before.second.atMs).day
            if (apart) visits += mutableListOf(next) else visits.last() += next
        }
        return visits.map { visit ->
            Logs(visit.groupBy({ it.first }, { it.second }).map { (light, seen) -> light.copy(observations = seen) })
        }
    }

    private fun patterns(visits: List<Logs>): List<Logs> = visits.fold(emptyList()) { patterns, visit ->
        val closest = patterns.filter { it.sameAs(visit) > 0 }.maxByOrNull { it.sameAs(visit) + it.closeness(visit) }
        if (closest != null) patterns.map { if (it === closest) it + visit else it } else patterns + visit
    }

    /** A pattern with few logs starts from what is settled around it, unless its logs disagree. */
    private fun informed(pattern: Logs, others: List<Logs>, neighbours: List<Logs>): CycleScores {
        val own = pattern.scores
        if (own.confidence >= CycleConfig.SETTLED) return own
        fun List<Logs>.settled() = filter { it.scores.confidence >= CycleConfig.SETTLED }

        var prior = pattern.prior
        for (other in others.settled()) {
            prior = prior.leaningTo(other.scores.best, 1 / (1 + exp(-other.sameAs(pattern))))
        }
        val nearby = neighbours.settled().map { it.scores.best }.distinct()
        if (nearby.size == 1) prior = prior.leaningTo(nearby.single(), CycleConfig.P_NEIGHBOUR_SAME)
        return if (prior == pattern.prior) own else CycleEstimator.score(pattern.lights, prior)
    }

    private fun Map<Int, Double>.leaningTo(cycle: Int, p: Double): Map<Int, Double> =
        (keys + cycle).associateWith { (1 - p) * (this[it] ?: 0.0) + if (it == cycle) p else 0.0 }

    private fun describe(light: LightLogs, pattern: Logs, scores: CycleScores): CyclePattern {
        val timing = CycleEstimator.timing(light, scores.best, scores.sameStartEveryDay)
        return CyclePattern(
            windows = pattern.windows,
            cycleSeconds = scores.best,
            confidence = scores.confidence,
            options = scores.cycles.entries.sortedByDescending { it.value }.take(CycleConfig.OPTIONS_KEPT)
                .map { CycleOption(it.key, it.value) },
            greenStart = timing.start,
            greenLength = timing.length,
            greenMeasured = light.observations.any {
                it is Observation.Seen && if (it.isRed) it.changed else it.countdown != null
            },
            sameStartEveryDay = scores.sameStartEveryDay,
            logs = light.observations.size,
            days = light.observations.distinctBy { LightTime(it.atMs).day }.size,
            lastDay = timing.day,
            lastLogMs = light.observations.maxOf { it.atMs }
        )
    }
}
