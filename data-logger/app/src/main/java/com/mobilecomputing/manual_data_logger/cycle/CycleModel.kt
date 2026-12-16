package com.mobilecomputing.manual_data_logger.cycle

import kotlinx.coroutines.flow.Flow
import kotlin.math.hypot
import kotlin.math.max

/**
 * What is known about the cycles of the lights, whoever worked it out.
 *
 * [LocalCycleSource] does it on the phone, from the user's own logs. A server fed by everyone's logs
 * can replace it: it would send the same [LightCycle]s, and nothing that uses them would change.
 */
interface CycleSource {
    /** By light id. Lights without any usable log are left out. */
    val cycles: Flow<Map<String, LightCycle>>
}

/**
 * A light and the patterns it follows. One is taken to hold at all hours, every day, until logs
 * contradict it. Then there are several, and [at] picks the one that applies.
 *
 * Plain values only, in this class and those it holds, so they can be sent as they are.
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
 * @property observations the logs of this light it rests on, for showing them
 * @property nextGreen the light of the same intersection that turns green next, if any has logs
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
    val lastLogMs: Long,
    val observations: List<Observation>,
    val nextGreen: NextGreen?
) {
    /** Sure enough to show a state. Below that, it would be a guess that looks like a fact. */
    val isSettled: Boolean get() = confidence >= CycleConfig.SETTLED

    /**
     * When a green ends, in seconds after midnight on [lastDay]. It is early if the green starts early or is
     * short, late if it starts late or is long: each side combines the same sides of both.
     */
    val greenEnd: Estimate
        get() = Estimate(
            greenStart.seconds + greenLength.seconds,
            below = hypot(greenStart.below, greenLength.below),
            above = hypot(greenStart.above, greenLength.above)
        )
}

/**
 * The lights of an intersection that turn green next, together, [after] seconds after this one's green starts.
 * This green has to end before theirs start.
 */
data class NextGreen(val lightIds: List<String>, val after: Estimate)

data class CycleOption(val seconds: Int, val probability: Double)

/**
 * Nine times out of ten between [seconds] − [below] and [seconds] + [above]. The two differ: a green that the next
 * light's start cuts short cannot end much later, but may end well earlier.
 */
data class Estimate(val seconds: Double, val below: Double, val above: Double) {
    constructor(seconds: Double, margin: Double) : this(seconds, margin, margin)

    /** The wider side, where one number has to do. */
    val margin: Double get() = max(below, above)
}

enum class DayKind { WEEKDAY, SATURDAY, SUNDAY }

/** Part of a kind of day, in seconds after midnight. */
data class TimeWindow(val day: DayKind, val from: Int, val to: Int)

/** The logs of one light, as the estimator reads them. Also what a phone would send to a server. */
data class LightLogs(
    val lightId: String,
    val latitude: Double,
    val longitude: Double,
    val crossingLength: Double, // metres
    val observations: List<Observation>
)

sealed interface Observation {
    val atMs: Long

    /** Set off after waiting since [sinceMs]: the light had just turned green. */
    data class SetOff(override val atMs: Long, val sinceMs: Long) : Observation

    /** Green, since the user walked straight across. */
    data class Green(override val atMs: Long) : Observation

    /**
     * The user saw the light and tapped its colour.
     *
     * @property countdown the seconds left, if they entered them
     * @property changed they had tapped the other colour a moment before, so it had probably just changed
     */
    data class Seen(
        override val atMs: Long,
        val isRed: Boolean,
        val countdown: Int? = null,
        val changed: Boolean = false
    ) : Observation
}
