"""Starting values, the same as CycleConfig.kt, where each one is explained."""

from .model import Period, TimeWindow

SETTLED = 0.9
OPTIONS_KEPT = 4

# Grouping
SAME_INTERSECTION_M = 60.0  # one controller, so one cycle
COORDINATED_M = 600.0
P_FOLLOWS = 0.6  # an intersection runs the cycle shared around it, rather than its own
VISIT_GAP_MS = 30 * 60_000

# Lights are assumed to run one plan at all hours, every day, until their logs show otherwise
P_UNCHANGED = 0.97

# For a light whose logs did show several plans: whether one seen at some moment runs at another
WINDOW_MARGIN_S = 30 * 60
P_SAME_HOURS = 0.97
P_SAME_PERIOD = 0.9
P_MORNING_EVENING = 0.87
P_MORNING_DAY = 0.35
P_DAY_EVENING = 0.33
P_NIGHT = 0.13
OTHER_DAY_KIND = 0.5

# How people behave, in seconds after the light turns green
DELAY_MEAN_S = 2.0
DELAY_SD_S = 2.5
DELAY_MIN_S = -1.5
DELAY_MAX_S = 12.0
ARRIVAL_S = 3.0  # the light may still have been green as they came to a stop
P_OUTLIER = 0.05  # crossed on red, or the app was wrong
P_MISSED_GREEN = 0.05  # waited through a green without noticing
P_AT_CHANGE = 0.7  # a tap that differs from the one before was made as the light changed
COUNTDOWN_SD_S = 1.5

# How long greens last
GREEN_BASE_S = 12.0
GREEN_PER_METRE_S = 0.6
SHORTER_FALLOFF_S = 3.0
LONGER_FALLOFF_S = 6.0
MIN_GREEN_S = 7

# The lights of one intersection are green in turn, except those that start together
TOGETHER_S = 6
CLEARANCE_S = 3  # from the end of one to the start of the next
P_OVERLAP = 0.05  # greens that start apart and still overlap

# How many of Incheon's signal controllers run each cycle (s):
# https://www.data.go.kr/data/15095520/fileData.do (as of 2024-12-31)
_MORNING_CYCLES = {
    75: 7, 80: 26, 85: 14, 90: 83, 100: 190, 105: 5, 110: 167, 120: 292, 130: 208, 135: 10, 140: 272,
    150: 618, 160: 584, 170: 320, 180: 292, 190: 19, 200: 64, 210: 8, 220: 27, 240: 6,
}
_DAY_CYCLES = {
    70: 13, 80: 36, 85: 32, 90: 99, 95: 13, 100: 223, 105: 5, 110: 212, 120: 311, 130: 219, 135: 62,
    140: 514, 150: 660, 160: 412, 165: 5, 170: 237, 180: 75, 190: 71, 200: 5, 210: 9,
}
_EVENING_CYCLES = {
    75: 7, 80: 28, 85: 28, 90: 71, 95: 7, 100: 190, 105: 5, 110: 159, 120: 318, 130: 156, 135: 13,
    140: 307, 150: 623, 160: 602, 170: 224, 180: 316, 190: 77, 200: 61, 220: 16,
}


def common_cycles(period: Period) -> dict[int, float]:
    """How common each cycle is at that time, as probabilities."""
    counts = {Period.MORNING: _MORNING_CYCLES, Period.EVENING: _EVENING_CYCLES}.get(period, _DAY_CYCLES)
    total = sum(counts.values())
    return {cycle: n / total for cycle, n in counts.items()}


_P_BETWEEN = {
    frozenset({Period.MORNING, Period.EVENING}): P_MORNING_EVENING,
    frozenset({Period.MORNING, Period.DAY}): P_MORNING_DAY,
    frozenset({Period.DAY, Period.EVENING}): P_DAY_EVENING,
}


def applies_at(window: TimeWindow, day, second_of_day: float) -> float:
    """For a light with several plans, how likely the one seen in [window] is to run at that moment."""
    away = max(window.start - second_of_day, second_of_day - window.end, 0.0)
    here = Period.of(window.start if second_of_day < window.start else window.end)
    there = Period.of(second_of_day)
    if away <= WINDOW_MARGIN_S:
        same_hours = P_SAME_HOURS
    elif here == there:
        same_hours = P_SAME_PERIOD
    else:
        same_hours = _P_BETWEEN.get(frozenset({here, there}), P_NIGHT)
    return same_hours if day == window.day else same_hours * OTHER_DAY_KIND


def applies_to(window: TimeWindow, other: TimeWindow) -> float:
    """The same between two windows."""
    if window.start <= other.end and other.start <= window.end:
        return applies_at(window, other.day, max(window.start, other.start))
    return max(applies_at(window, other.day, other.start), applies_at(window, other.day, other.end))
