package com.mobilecomputing.manual_data_logger.cycle

import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.min

/** What a light is expected to show at some moment. An estimate: never a reason to cross. */
sealed interface Forecast {
    /** The pattern it comes from, if there is one. */
    val pattern: CyclePattern?

    /**
     * @property secondsLeft until it changes
     * @property margin on [secondsLeft], nine times out of ten, if the pattern is right
     * @property applies how likely [pattern] is to be running now, 0 - 1
     * @property aligned how likely its greens are to start at the same times today, 0 - 1
     * @property assumed never seen at such an hour or on such a day, but nothing says it changes
     * @property contradicted newer logs from the same hours disagree; [applies] already counts it
     */
    data class Known(
        override val pattern: CyclePattern,
        val isGreen: Boolean,
        val secondsLeft: Int,
        val margin: Double,
        val applies: Double,
        val aligned: Double,
        val assumed: Boolean = false,
        val contradicted: Boolean = false
    ) : Forecast {
        /** How long this colour lasts in all. */
        val phaseSeconds: Double
            get() = if (isGreen) pattern.greenLength.seconds else pattern.cycleSeconds - pattern.greenLength.seconds

        /** How likely the countdown is to be right, 0 - 1. */
        val reliability: Double get() = min(pattern.confidence * applies * aligned, 0.99)
    }

    /** No cycle is sure enough to say anything. */
    data class Unknown(override val pattern: CyclePattern?) : Forecast
}

fun LightCycle.at(epochMs: Long): Forecast {
    val now = LightTime(epochMs)
    val ranked = patterns
        .map { pattern -> pattern to pattern.windows.maxOf { it.appliesAt(now.dayKind, now.secondOfDay) } }
        // For the same hours, the newer one: the plan may have been changed.
        .sortedWith(compareByDescending<Pair<CyclePattern, Double>> { it.second }.thenByDescending { it.first.lastLogMs })
    val (pattern, applies) = ranked.firstOrNull { it.first.isSettled }
        ?: return Forecast.Unknown(ranked.firstOrNull()?.first)
    // A newer pattern for these very hours is only a separate one because its logs disagree.
    val contradicted = ranked.first().let { (other, otherApplies) -> other !== pattern && otherApplies == applies }

    val assumed = patterns.size == 1 && applies < CycleConfig.P_UNCHANGED

    val elapsed = (now.secondOfDay - pattern.greenStart.seconds).mod(pattern.cycleSeconds.toDouble())
    val isGreen = elapsed < pattern.greenLength.seconds
    val left = (if (isGreen) pattern.greenLength.seconds else pattern.cycleSeconds.toDouble()) - elapsed
    return Forecast.Known(
        pattern = pattern,
        isGreen = isGreen,
        secondsLeft = ceil(left).toInt(),
        margin = if (isGreen) hypot(pattern.greenStart.margin, pattern.greenLength.margin) else pattern.greenStart.margin,
        applies = when {
            assumed -> CycleConfig.P_UNCHANGED
            contradicted -> applies * CycleConfig.SUPERSEDED
            else -> applies
        },
        aligned = if (now.day == pattern.lastDay) 1.0 else pattern.sameStartEveryDay,
        assumed = assumed,
        contradicted = contradicted
    )
}
