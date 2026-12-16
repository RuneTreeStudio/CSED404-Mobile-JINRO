package com.mobilecomputing.manual_data_logger.cycle

/**
 * A light and the patterns it follows. One is taken to hold at all hours, every day, until logs
 * contradict it. Then there are several, and [at] picks the one that applies.
 *
 * The cloud works it out (cloud/src/estimator/) and sends it with these very names.
 */
data class LightCycle(val lightId: String, val patterns: List<CyclePattern>)

/**
 * A repeating green and red.
 *
 * @property windows when it was seen
 * @property confidence that [cycleSeconds] is right, 0 - 1
 * @property options the likeliest cycles, this one included, best first
 * @property greenStart when a green starts, in seconds after midnight on [lastDay]. Others start every
 *   [cycleSeconds] before and after it.
 * @property greenMeasured the end of a green was seen; otherwise its length is estimated, from the crossing's
 *   and from when the next light of the intersection starts
 * @property sameStartEveryDay how likely greens are to start at the same times on other days, 0 - 1
 * @property logs how many logs of this light it rests on
 * @property days on how many dates. After only one, [sameStartEveryDay] is an assumption.
 * @property lastDay days since 1970, where the light is
 */
data class CyclePattern(
    val windows: List<TimeWindow>,
    val cycleSeconds: Int,
    val confidence: Double,
    val options: List<CycleOption>,
    val greenStart: Estimate,
    val greenLength: Estimate,
    val greenMeasured: Boolean,
    val sameStartEveryDay: Double,
    val logs: Int,
    val days: Int,
    val lastDay: Long,
    val lastLogMs: Long
) {
    /** Sure enough to show a state. Below that, it would be a guess that looks like a fact. */
    val isSettled: Boolean get() = confidence >= CycleConfig.SETTLED
}

data class CycleOption(val seconds: Int, val probability: Double)

/** Right to within [margin], nine times out of ten. */
data class Estimate(val seconds: Double, val margin: Double)

enum class DayKind { WEEKDAY, SATURDAY, SUNDAY }

/** Part of a kind of day, in seconds after midnight. */
data class TimeWindow(val day: DayKind, val from: Int, val to: Int)
