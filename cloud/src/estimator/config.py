"""Starting values. docs/cycle-estimation.md says how they were chosen.

Pohang publishes no signal timings, so what is typical comes from the 3,216 controllers in Incheon's police file:
https://www.data.go.kr/data/15095520/fileData.do (as of 2024-12-31).

Those from SETTLED to OTHER_DAY_KIND that the app's CycleConfig.kt has too must stay the same there.
"""

from .model import Period, TimeWindow

SETTLED = 0.9
OPTIONS_KEPT = 4

# Grouping
SAME_INTERSECTION_M = 60.0  # one controller, so one cycle
COORDINATED_M = 600.0
# Whether an intersection runs the cycle shared around it, rather than its own. Fits Incheon, where 56% of the
# controllers numbered one after the other have the same one, and 40% of those three apart.
P_FOLLOWS = 0.6
VISIT_GAP_MS = 30 * 60_000

# Lights are assumed to run one plan at all hours, every day, until their logs show otherwise. Not quite
# certain, so that logs can. An assumption: in Incheon, most controllers do change plan.
P_UNCHANGED = 0.97

# For a light whose logs did show several plans: whether one seen at some moment runs at another. The figures
# for periods are how often a controller has the same cycle in both; for the night, the evening cycle against
# the day's shortest one.
WINDOW_MARGIN_S = 30 * 60
P_SAME_HOURS = 0.97  # a guess
P_SAME_PERIOD = 0.9  # a guess
P_MORNING_EVENING = 0.87
P_MORNING_DAY = 0.35
P_DAY_EVENING = 0.33
P_NIGHT = 0.13
OTHER_DAY_KIND = 0.5  # a guess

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

# How long greens last, fitted on the 7,737 crossings whose length and green 14 other cities publish:
# https://www.data.go.kr/data/15028201/standard.do (as of December 2026). Wide crossings get less than the
# official rule of 7 s plus 1 s per metre, and narrow ones a little more.
GREEN_BASE_S = 12.0
GREEN_PER_METRE_S = 0.6
SHORTER_FALLOFF_S = 3.0
LONGER_FALLOFF_S = 6.0
MIN_GREEN_S = 7

# The lights of one intersection are green in turn, except those that start together
TOGETHER_S = 6
CLEARANCE_S = 3  # from the end of one to the start of the next: the shortest yellow, a guess
P_OVERLAP = 0.05  # greens that start apart and still overlap, a guess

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
