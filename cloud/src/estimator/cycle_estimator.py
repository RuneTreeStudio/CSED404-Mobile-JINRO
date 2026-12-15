"""Scores every common cycle by how well it explains the logs of one intersection. As CycleEstimator.kt."""

import math
from collections import defaultdict
from dataclasses import dataclass

from . import config
from .model import Estimate, Green, LightLogs, Observation, SetOff, day_of, second_of_day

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
        either = _log_sum([same, separate])
        joint[cycle] = _ln(p) + either
        same_start[cycle] = math.exp(same - either)
    total = _log_sum(joint.values())
    return CycleScores({cycle: math.exp(j - total) for cycle, j in joint.items()}, total, same_start)


def timings(lights: list[LightLogs], cycle: int, same_start_every_day: float) -> dict[str, Timing]:
    """The timing of each light of one intersection, by light id.

    Their greens take turns, so each has to end before the next one starts.
    """
    phases = [_LightFit(light, cycle).phase(same_start_every_day) for light in lights]
    result = {}
    for light, phase in zip(lights, phases):
        limits = [
            phase.limited_by(other, 1.0 if other.day == phase.day else same_start_every_day)
            for other in phases if other is not phase
        ]
        result[light.light_id] = phase.timing(lambda green: math.prod(limit(green) for limit in limits))
    return result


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
        self.days = dict(sorted(days.items()))
        self.greens = _green_lengths(light.crossing_length, cycle)
        self.scores = {green: self._scores(green) for green in self.greens}
        self.log_same_start = _log_sum(
            [math.log(p) + _log_mean(_total(self.scores[green])) for green, p in self.greens.items()])
        self.log_separate_starts = _log_sum(
            [math.log(p) + sum(map(_log_mean, self.scores[green])) for green, p in self.greens.items()])

    def _scores(self, green: int) -> list[list[float]]:
        """By day: the logarithm of the likelihood for each second the green may start."""
        return [
            [sum(math.log(_likelihood(o, self.cycle, start, green)) for o in seen) for start in range(self.cycle)]
            for seen in self.days.values()
        ]

    def phase(self, same_start_every_day: float) -> "_Phase":
        weights = {}
        for green, p in self.greens.items():
            scores = self.scores[green]
            others = sum(map(_log_mean, scores[:-1]))
            same = _total(scores)
            weights[green] = [
                same_start_every_day * math.exp(math.log(p) + same[start] - self.log_same_start)
                + (1 - same_start_every_day)
                * math.exp(math.log(p) + others + scores[-1][start] - self.log_separate_starts)
                for start in range(self.cycle)
            ]
        return _Phase(max(self.days), self.cycle, weights)


class _Phase:
    """weights: by green length, the probability of each second the green may start on [day]"""

    def __init__(self, day: int, cycle: int, weights: dict[int, list[float]]) -> None:
        self.day, self.cycle, self.weights = day, cycle, weights
        self.starts = [sum(column) for column in zip(*weights.values())]

    def limited_by(self, other: "_Phase", same_clock: float):
        """How likely a green of each length is to be over when the [other] light's starts.

        same_clock: how likely both starts are to hold on the same day
        """
        cycle = self.cycle
        total = sum(self.starts) * sum(other.starts)
        apart = [
            sum(p * other.starts[(start + gap) % cycle] for start, p in enumerate(self.starts)) / total
            for gap in range(cycle)
        ]

        def limit(green: int) -> float:
            in_turn = range(config.TOGETHER_S + 1, min(cycle - config.TOGETHER_S, green + config.CLEARANCE_S))
            return 1 - same_clock * (1 - config.P_OVERLAP) * sum(apart[gap] for gap in in_turn)

        return limit

    def timing(self, chance_to_last) -> Timing:
        """chance_to_last: how likely a green of each length is, besides what the light's own logs say"""
        by_start = [0.0] * self.cycle
        by_length = [0.0] * (max(self.weights) + 1)
        for green, weight in self.weights.items():
            chance = chance_to_last(green)
            for start, p in enumerate(weight):
                by_start[start] += p * chance
                by_length[green] += p * chance
        # Starts go round in a circle: unroll it around the likeliest one before taking the middle.
        top = by_start.index(max(by_start))
        half = self.cycle // 2
        around = _middle([by_start[(top - half + i) % self.cycle] for i in range(self.cycle)])
        start = Estimate((around.seconds + top - half) % self.cycle, around.margin)
        return Timing(self.day, start, _middle(by_length))


def _since_start(at_ms: int, start: float, cycle: int) -> float:
    """Seconds since the last green started; slightly negative just before one."""
    elapsed = (second_of_day(at_ms) - start) % cycle
    return elapsed - cycle if elapsed >= cycle + config.DELAY_MIN_S else elapsed


def _likelihood(observation: Observation, cycle: int, start: int, green: int) -> float:
    elapsed = _since_start(observation.at_ms, start, cycle)
    is_green = 0 <= elapsed < green
    right = 1 - config.P_OUTLIER
    any_time = config.P_OUTLIER / cycle

    if isinstance(observation, SetOff):
        red_seen = (observation.at_ms - observation.since_ms) / 1000 - elapsed - config.ARRIVAL_S
        fits = 1.0 if red_seen <= cycle - green + ROUNDING_S else config.P_MISSED_GREEN
        return right * fits * _delay_density(elapsed) + any_time
    if isinstance(observation, Green):  # when they arrived says nothing: it depends on the light they came from
        return right if is_green else config.P_OUTLIER

    matches = is_green != observation.is_red
    if observation.countdown is not None:
        if observation.is_red:
            left = (start - second_of_day(observation.at_ms)) % cycle
        else:
            left = green - elapsed
        error = (left - observation.countdown) / config.COUNTDOWN_SD_S
        density = math.exp(-error * error / 2) / (config.COUNTDOWN_SD_S * math.sqrt(2 * math.pi))
        return (right * density if matches else 0.0) + any_time
    if observation.changed:
        since_change = _since_start(observation.at_ms, start + green, cycle) if observation.is_red else elapsed
        otherwise = (1 - config.P_AT_CHANGE) / cycle if matches else 0.0
        return right * (config.P_AT_CHANGE * _delay_density(since_change) + otherwise) + any_time
    return right if matches else config.P_OUTLIER


def _delay_weight(delay: float) -> float:
    if not config.DELAY_MIN_S <= delay <= config.DELAY_MAX_S:
        return 0.0
    z = (delay - config.DELAY_MEAN_S) / config.DELAY_SD_S
    return math.exp(-z * z / 2)


_DELAY_TOTAL = sum(_delay_weight(i / 10) for i in range(-50, 200)) / 10


def _delay_density(delay: float) -> float:
    """How likely people are to set off, or tap, this long after a change."""
    return _delay_weight(delay) / _DELAY_TOTAL


def _green_lengths(crossing_length: float, cycle: int) -> dict[int, float]:
    """How likely each green length is for a crossing this long, before looking at the logs."""
    usual = config.GREEN_BASE_S + config.GREEN_PER_METRE_S * crossing_length
    weights = {
        green: math.exp((green - usual) / config.SHORTER_FALLOFF_S if green < usual
                        else (usual - green) / config.LONGER_FALLOFF_S)
        for green in range(config.MIN_GREEN_S, cycle - 5)
    }
    total = sum(weights.values())
    return {green: w / total for green, w in weights.items() if w / total > 1e-5}


def _middle(weights: list[float]) -> Estimate:
    """The middle of a distribution, and a margin that holds 90% of it."""
    total = sum(weights)

    def reaching(share: float) -> int:
        run = 0.0
        for i, weight in enumerate(weights):
            run += weight / total
            if run >= share - 1e-9:
                return i
        return len(weights) - 1

    median = reaching(0.5)
    return Estimate(float(median), float(max(median - reaching(0.05), reaching(0.95) - median)))


def _total(scores: list[list[float]]) -> list[float]:
    return scores[0] if len(scores) == 1 else [sum(column) for column in zip(*scores)]


def _ln(p: float) -> float:
    return math.log(p) if p > 0 else -math.inf  # math.log(0) raises, where Kotlin gives -infinity


def _log_sum(values) -> float:
    values = list(values)
    top = max(values)
    return top + math.log(sum(math.exp(v - top) for v in values))


def _log_mean(values: list[float]) -> float:
    return _log_sum(values) - math.log(len(values))
