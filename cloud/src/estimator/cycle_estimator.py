"""Scores every common cycle by how well it explains the logs of one intersection.

Every green length and every second it may start are computed at once, in arrays of shape (length, start).
"""

import math
from collections import defaultdict
from dataclasses import dataclass

import numpy as np

from . import config
from .model import Estimate, Green, LightLogs, NextGreen, Observation, SetOff, day_of, second_of_day

ROUNDING_S = 0.001  # so that rounding does not settle a tie


@dataclass(frozen=True)
class CycleScores:
    """
    cycles: the probability of each cycle
    log_evidence: how well the logs are explained overall, to compare ways of grouping them
    same_start: for each cycle, how likely greens are to start at the same times every day
    """

    cycles: dict[int, float]
    log_evidence: float
    same_start: dict[int, float]

    @property
    def best(self) -> int:
        return max(self.cycles, key=self.cycles.get)

    @property
    def confidence(self) -> float:
        return self.cycles[self.best]

    @property
    def same_start_every_day(self) -> float:
        return self.same_start[self.best]


@dataclass(frozen=True)
class Timing:
    """day: the latest day of logs, which [start] is about"""

    day: int
    start: Estimate
    length: Estimate


def score(lights: list[LightLogs], prior: dict[int, float]) -> CycleScores:
    """[prior]: how likely each cycle is before looking at the logs. The lights share their cycle, not their timing."""
    joint, same_start = {}, {}
    for cycle, p in prior.items():
        fits = [_LightFit(light, cycle) for light in lights]
        same = sum(fit.log_same_start for fit in fits) + math.log(config.P_UNCHANGED)
        separate = sum(fit.log_separate_starts for fit in fits) + math.log(1 - config.P_UNCHANGED)
        either = float(np.logaddexp(same, separate))
        joint[cycle] = _ln(p) + either
        same_start[cycle] = math.exp(same - either)
    total = float(_log_sum(np.array(list(joint.values()))))
    return CycleScores({cycle: math.exp(j - total) for cycle, j in joint.items()}, total, same_start)


def timings(lights: list[LightLogs], cycle: int, same_start_every_day: float) -> dict[str, Timing]:
    """The timing of each light of one intersection, by light id.

    Their greens take turns, so each has to end before the next one starts.
    """
    phases = [_LightFit(light, cycle).phase(same_start_every_day) for light in lights]
    own = {}
    for light, phase in zip(lights, phases):
        limits = [
            phase.limited_by(other, 1.0 if other.day == phase.day else same_start_every_day)
            for other in phases if other is not phase
        ]
        own[light.light_id] = phase.timing(math.prod(limits, start=np.ones(len(phase.greens))))
    return own


def next_green(light_id: str, timings: dict[str, Timing], cycle: int, same_start_every_day: float) -> NextGreen | None:
    """From the middles of the starts. Only to show it: the limits in [timings] weigh every possible start."""
    mine = timings[light_id]
    gaps = {
        id_: (other.start.seconds - mine.start.seconds) % cycle for id_, other in timings.items()
        if id_ != light_id and (other.day == mine.day or same_start_every_day >= 0.5)
    }
    in_turn = {id_: gap for id_, gap in gaps.items() if config.TOGETHER_S < gap < cycle - config.TOGETHER_S}
    if not in_turn:
        return None
    first = min(in_turn.values())
    together = sorted(id_ for id_, gap in in_turn.items() if gap <= first + config.TOGETHER_S)
    margin = max(math.hypot(mine.start.margin, timings[id_].start.margin) for id_ in together)
    return NextGreen(tuple(together), Estimate(first, margin, margin))


class _LightFit:
    """One light's logs against one cycle, for every green start and length.

    Only a controller that restarts its cycles at fixed times shows the same starts every day, so both
    cases are kept: the same start on all days, or one per day.
    """

    def __init__(self, light: LightLogs, cycle: int) -> None:
        self.cycle = cycle
        days = defaultdict(list)
        for observation in light.observations:
            days[day_of(observation.at_ms)].append(observation)
        self.last_day = max(days)
        self.greens, p = _green_lengths(light.crossing_length, cycle)
        self.log_p = np.log(p)

        # The logarithm of the likelihood of the logs, in all and on the last day, and its mean over the
        # starts for the days before.
        self.same = np.zeros((len(self.greens), cycle))
        self.others = np.zeros(len(self.greens))
        for day in sorted(days):
            self.last = sum(np.log(_likelihood(o, cycle, self.greens)) for o in days[day])
            self.same += self.last
            if day != self.last_day:
                self.others += _log_mean(self.last)

        self.log_same_start = _log_sum(self.log_p + _log_mean(self.same))
        self.log_separate_starts = _log_sum(self.log_p + self.others + _log_mean(self.last))

    def phase(self, same_start_every_day: float) -> "_Phase":
        same = np.exp(self.log_p[:, None] + self.same - self.log_same_start)
        separate = np.exp((self.log_p + self.others)[:, None] + self.last - self.log_separate_starts)
        weights = same_start_every_day * same + (1 - same_start_every_day) * separate
        return _Phase(self.last_day, self.cycle, self.greens, weights)


class _Phase:
    """weights: for each green length, the probability of each second the green may start on [day]"""

    def __init__(self, day: int, cycle: int, greens: np.ndarray, weights: np.ndarray) -> None:
        self.day, self.cycle, self.greens, self.weights = day, cycle, greens, weights
        self.starts = weights.sum(axis=0)

    def limited_by(self, other: "_Phase", same_clock: float) -> np.ndarray:
        """How likely a green of each length is to be over when the [other] light's starts.

        same_clock: how likely both starts are to hold on the same day
        """
        cycle = self.cycle
        total = self.starts.sum() * other.starts.sum()
        apart = np.array([self.starts @ np.roll(other.starts, -gap) for gap in range(cycle)]) / total
        apart[:config.TOGETHER_S + 1] = 0  # they start together
        apart[cycle - config.TOGETHER_S:] = 0
        before = np.concatenate([[0.0], np.cumsum(apart)])  # before[n]: less than n seconds apart
        clash = before[np.minimum(self.greens + config.CLEARANCE_S, cycle)]
        return 1 - same_clock * (1 - config.P_OVERLAP) * clash

    def timing(self, chance_to_last: np.ndarray) -> Timing:
        """chance_to_last: how likely a green of each length is, besides what the light's own logs say"""
        weights = self.weights * chance_to_last[:, None]
        by_start = weights.sum(axis=0)
        by_length = np.zeros(self.greens[-1] + 1)
        by_length[self.greens] = weights.sum(axis=1)
        # Starts go round in a circle: unroll it around the likeliest one before taking the middle.
        top = int(by_start.argmax())
        half = self.cycle // 2
        around = _middle(np.roll(by_start, half - top))
        start = Estimate((around.seconds + top - half) % self.cycle, around.below, around.above)
        return Timing(self.day, start, _middle(by_length))


def _since_start(at_ms: int, starts: np.ndarray, cycle: int) -> np.ndarray:
    """Seconds since the last green started; slightly negative just before one."""
    elapsed = (second_of_day(at_ms) - starts) % cycle
    return np.where(elapsed >= cycle + config.DELAY_MIN_S, elapsed - cycle, elapsed)


def _likelihood(observation: Observation, cycle: int, greens: np.ndarray) -> np.ndarray:
    """How likely it is, for each green length (rows) and each second the green may start (columns)."""
    green = greens[:, None]
    start = np.arange(cycle)
    elapsed = _since_start(observation.at_ms, start, cycle)
    is_green = (0 <= elapsed) & (elapsed < green)
    right = 1 - config.P_OUTLIER
    any_time = config.P_OUTLIER / cycle

    if isinstance(observation, SetOff):
        red_seen = (observation.at_ms - observation.since_ms) / 1000 - elapsed - config.ARRIVAL_S
        fits = np.where(red_seen <= cycle - green + ROUNDING_S, 1.0, config.P_MISSED_GREEN)
        return right * fits * _delay_density(elapsed) + any_time
    if isinstance(observation, Green):  # when they arrived says nothing: it depends on the light they came from
        return np.where(is_green, right, config.P_OUTLIER)

    matches = is_green != observation.is_red
    if observation.countdown is not None:
        if observation.is_red:
            left = (start - second_of_day(observation.at_ms)) % cycle
        else:
            left = green - elapsed
        error = (left - observation.countdown) / config.COUNTDOWN_SD_S
        density = np.exp(-error * error / 2) / (config.COUNTDOWN_SD_S * math.sqrt(2 * math.pi))
        return right * density * matches + any_time
    if observation.changed:
        since_change = _since_start(observation.at_ms, start + green, cycle) if observation.is_red else elapsed
        otherwise = (1 - config.P_AT_CHANGE) / cycle * matches
        return right * (config.P_AT_CHANGE * _delay_density(since_change) + otherwise) + any_time
    return np.where(matches, right, config.P_OUTLIER)


def _delay_weight(delay: np.ndarray) -> np.ndarray:
    z = (delay - config.DELAY_MEAN_S) / config.DELAY_SD_S
    return np.where((config.DELAY_MIN_S <= delay) & (delay <= config.DELAY_MAX_S), np.exp(-z * z / 2), 0.0)


_DELAY_TOTAL = _delay_weight(np.arange(-50, 200) / 10).sum() / 10


def _delay_density(delay: np.ndarray) -> np.ndarray:
    """How likely people are to set off, or tap, this long after a change."""
    return _delay_weight(delay) / _DELAY_TOTAL


def _green_lengths(crossing_length: float, cycle: int) -> tuple[np.ndarray, np.ndarray]:
    """The green lengths a crossing this long may have, and how likely each is before looking at the logs."""
    usual = config.GREEN_BASE_S + config.GREEN_PER_METRE_S * crossing_length
    greens = np.arange(config.MIN_GREEN_S, cycle - 5)
    weights = np.exp(np.where(greens < usual, (greens - usual) / config.SHORTER_FALLOFF_S,
                              (usual - greens) / config.LONGER_FALLOFF_S))
    p = weights / weights.sum()
    return greens[p > 1e-5], p[p > 1e-5]


def _middle(weights: np.ndarray) -> Estimate:
    """The middle of a distribution, and how far below and above it 90% of it lies."""
    reached = np.cumsum(weights / weights.sum())
    low, median, high = (min(int(np.searchsorted(reached, share - 1e-9)), len(weights) - 1)
                         for share in (0.05, 0.5, 0.95))
    return Estimate(float(median), float(median - low), float(high - median))


def _ln(p: float) -> float:
    return math.log(p) if p > 0 else -math.inf  # math.log(0) raises, where Kotlin gives -infinity


def _log_sum(values: np.ndarray) -> np.ndarray:
    """Along the last axis."""
    top = values.max(axis=-1, keepdims=True)
    return top[..., 0] + np.log(np.exp(values - top).sum(axis=-1))


def _log_mean(values: np.ndarray) -> np.ndarray:
    return _log_sum(values) - math.log(values.shape[-1])
