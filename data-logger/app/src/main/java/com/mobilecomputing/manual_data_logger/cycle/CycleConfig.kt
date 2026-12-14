package com.mobilecomputing.manual_data_logger.cycle

/**
 * Starting values, shared with tools/estimate_cycles.py where the names match.
 *
 * Pohang publishes no signal timings, so what is typical comes from the 3,216 controllers in Incheon's
 * police file: https://www.data.go.kr/data/15095520/fileData.do (as of 2024-12-31).
 */
object CycleConfig {
    const val SETTLED = 0.9
    const val OPTIONS_KEPT = 4

    // Grouping
    const val SAME_INTERSECTION_M = 60.0 // one controller, so one cycle
    const val COORDINATED_M = 600.0
    // Whether an intersection runs the cycle shared around it, rather than its own. Fits Incheon, where 56% of
    // the controllers numbered one after the other have the same one, and 40% of those three apart.
    const val P_FOLLOWS = 0.6
    const val VISIT_GAP_MS = 30 * 60_000L

    // Lights are assumed to run one plan at all hours, every day, until their logs show otherwise. Not
    // quite certain, so that logs can. An assumption: in Incheon, most controllers do change plan.
    const val P_UNCHANGED = 0.97

    // For a light whose logs did show several plans: whether one seen at some moment runs at another.
    // The figures for periods are how often a controller has the same cycle in both; for the night, the
    // evening cycle against the day's shortest one.
    const val WINDOW_MARGIN_S = 30 * 60
    const val P_SAME_HOURS = 0.97 // a guess
    const val P_SAME_PERIOD = 0.9 // a guess
    const val P_MORNING_EVENING = 0.87
    const val P_MORNING_DAY = 0.35
    const val P_DAY_EVENING = 0.33
    const val P_NIGHT = 0.13
    const val OTHER_DAY_KIND = 0.5 // a guess
    const val SUPERSEDED = 0.5 // something newer disagrees, without being settled itself

    // How people behave, in seconds after the light turns green
    const val DELAY_MEAN_S = 2.0
    const val DELAY_SD_S = 2.5
    const val DELAY_MIN_S = -1.5
    const val DELAY_MAX_S = 12.0
    const val ARRIVAL_S = 3.0 // the light may still have been green as they came to a stop
    const val P_OUTLIER = 0.05 // crossed on red, or the app was wrong
    const val P_MISSED_GREEN = 0.05 // waited through a green without noticing
    const val P_AT_CHANGE = 0.7 // a tap that differs from the one before was made as the light changed
    const val COUNTDOWN_SD_S = 1.5

    // How long greens last, fitted on the 7,737 crossings whose length and green 14 other cities publish:
    // https://www.data.go.kr/data/15028201/standard.do (as of December 2026). Wide crossings get less than
    // the official rule of 7 s plus 1 s per metre, and narrow ones a little more.
    const val GREEN_BASE_S = 12.0
    const val GREEN_PER_METRE_S = 0.6
    const val SHORTER_FALLOFF_S = 3.0
    const val LONGER_FALLOFF_S = 6.0
    const val MIN_GREEN_S = 7

    // The lights of one intersection are green in turn, except those that start together
    const val TOGETHER_S = 6
    const val CLEARANCE_S = 3 // from the end of one to the start of the next: the shortest yellow, a guess
    const val P_OVERLAP = 0.05 // greens that start apart and still overlap, a guess

    private val MORNING_CYCLES = mapOf(
        75 to 7, 80 to 26, 85 to 14, 90 to 83, 100 to 190, 105 to 5, 110 to 167, 120 to 292, 130 to 208,
        135 to 10, 140 to 272, 150 to 618, 160 to 584, 170 to 320, 180 to 292, 190 to 19, 200 to 64,
        210 to 8, 220 to 27, 240 to 6
    )
    private val DAY_CYCLES = mapOf(
        70 to 13, 80 to 36, 85 to 32, 90 to 99, 95 to 13, 100 to 223, 105 to 5, 110 to 212, 120 to 311,
        130 to 219, 135 to 62, 140 to 514, 150 to 660, 160 to 412, 165 to 5, 170 to 237, 180 to 75,
        190 to 71, 200 to 5, 210 to 9
    )
    private val EVENING_CYCLES = mapOf(
        75 to 7, 80 to 28, 85 to 28, 90 to 71, 95 to 7, 100 to 190, 105 to 5, 110 to 159, 120 to 318,
        130 to 156, 135 to 13, 140 to 307, 150 to 623, 160 to 602, 170 to 224, 180 to 316, 190 to 77,
        200 to 61, 220 to 16
    )

    /** How common each cycle is at that time, as probabilities. */
    fun commonCycles(period: Period): Map<Int, Double> {
        val counts = when (period) {
            Period.MORNING -> MORNING_CYCLES
            Period.EVENING -> EVENING_CYCLES
            Period.DAY, Period.NIGHT -> DAY_CYCLES
        }
        val total = counts.values.sum().toDouble()
        return counts.mapValues { it.value / total }
    }
}

/** For a light with several plans, how likely the one seen in this window is to run at [secondOfDay] on a [day]. */
fun TimeWindow.appliesAt(day: DayKind, secondOfDay: Double): Double {
    val away = maxOf(from - secondOfDay, secondOfDay - to, 0.0)
    val here = Period.of(if (secondOfDay < from) from.toDouble() else to.toDouble())
    val there = Period.of(secondOfDay)
    val sameHours = when {
        away <= CycleConfig.WINDOW_MARGIN_S -> CycleConfig.P_SAME_HOURS
        here == there -> CycleConfig.P_SAME_PERIOD
        else -> when (setOf(here, there)) {
            setOf(Period.MORNING, Period.EVENING) -> CycleConfig.P_MORNING_EVENING
            setOf(Period.MORNING, Period.DAY) -> CycleConfig.P_MORNING_DAY
            setOf(Period.DAY, Period.EVENING) -> CycleConfig.P_DAY_EVENING
            else -> CycleConfig.P_NIGHT
        }
    }
    return if (day == this.day) sameHours else sameHours * CycleConfig.OTHER_DAY_KIND
}

/** The same between two windows. */
fun TimeWindow.appliesTo(other: TimeWindow): Double =
    if (from <= other.to && other.from <= to) appliesAt(other.day, maxOf(from, other.from).toDouble())
    else maxOf(appliesAt(other.day, other.from.toDouble()), appliesAt(other.day, other.to.toDouble()))
