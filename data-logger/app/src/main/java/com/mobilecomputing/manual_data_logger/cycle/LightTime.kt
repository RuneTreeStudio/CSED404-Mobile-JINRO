package com.mobilecomputing.manual_data_logger.cycle

private const val ZONE_MS = 9 * 3_600_000L // Korea: no daylight saving. The phone may be set elsewhere.
const val DAY_S = 86_400
private const val DAY_MS = DAY_S * 1000L

/** The date and time on the light's clock. */
@JvmInline
value class LightTime(val epochMs: Long) {
    /** Days since 1970. */
    val day: Long get() = (epochMs + ZONE_MS).floorDiv(DAY_MS)
    val secondOfDay: Double get() = (epochMs + ZONE_MS).mod(DAY_MS) / 1000.0

    // Public holidays often run the Sunday plan. They are not known here, so they count as ordinary days.
    val dayKind: DayKind
        get() = when ((day + 3).mod(7)) { // 1 January 1970 was a Thursday; 0 is Monday
            5 -> DayKind.SATURDAY
            6 -> DayKind.SUNDAY
            else -> DayKind.WEEKDAY
        }
}

/** Parts of the day that tend to have their own signal plan. */
enum class Period {
    MORNING, DAY, EVENING, NIGHT;

    companion object {
        fun of(secondOfDay: Double): Period = when ((secondOfDay / 3600).toInt()) {
            in 7..9 -> MORNING
            in 10..16 -> DAY
            in 17..20 -> EVENING
            else -> NIGHT
        }
    }
}
