package com.mobilecomputing.manual_data_logger.cycle

/** How far to trust a pattern of the cloud now, and how to draw logs on it. The same values as cloud/src/estimator/config.py, which explains them. */
object CycleConfig {
    const val SETTLED = 0.9

    // A light is assumed to run one plan at all hours, every day, until its logs show otherwise
    const val P_UNCHANGED = 0.97

    // For a light whose logs did show several plans: whether one seen at some moment runs at another
    const val WINDOW_MARGIN_S = 30 * 60
    const val P_SAME_HOURS = 0.97
    const val P_SAME_PERIOD = 0.9
    const val P_MORNING_EVENING = 0.87
    const val P_MORNING_DAY = 0.35
    const val P_DAY_EVENING = 0.33
    const val P_NIGHT = 0.13
    const val OTHER_DAY_KIND = 0.5
    const val SUPERSEDED = 0.5 // something newer disagrees, without being settled itself. Only used here

    // To draw the logs as the cloud reads them
    const val VISIT_GAP_MS = 30 * 60_000L
    const val COUNTDOWN_SD_S = 1.5

    // Seconds from a change to the log of it: five times in a hundred less, half the time less, five times more
    const val DELAY_LOW_S = -0.86
    const val DELAY_MIDDLE_S = 2.25
    const val DELAY_HIGH_S = 6.21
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
