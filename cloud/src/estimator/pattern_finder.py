"""Sorts logs into the patterns they belong to, and estimates each.

Lights are assumed not to change plan, so every visit to an intersection joins a pattern, whatever the
day and the hour, unless it contradicts them all. Then it starts a new one, and leaves the others as
they were.
"""

import dataclasses
import functools
import math

from . import config, cycle_estimator
from .cycle_estimator import CycleScores
from .model import (
    CycleOption, CyclePattern, LightCycle, LightLogs, Period, Seen, SetOff, TimeWindow, day_kind, day_of, metres_between,
    second_of_day,
)


def find(lights: list[LightLogs]) -> dict[str, LightCycle]:
    """By light id. Lights without any log are left out."""
    groups = [(intersection, _patterns(_visits(intersection)))
              for intersection in _intersections([light for light in lights if light.observations])]
    found = {}
    for intersection, patterns in groups:
        neighbours = [
            others for other, others in groups
            if other is not intersection and _distance(intersection, other) <= config.COORDINATED_M
        ]
        described = [
            _describe(pattern, _informed(pattern, [p for p in patterns if p is not pattern], neighbours))
            for pattern in patterns
        ]
        for light in intersection:
            own = [by_light[light.light_id] for by_light in described if light.light_id in by_light]
            own.sort(key=lambda pattern: pattern.last_log_ms, reverse=True)
            found[light.light_id] = LightCycle(light.light_id, tuple(own))
    return found


def _intersections(lights: list[LightLogs]) -> list[list[LightLogs]]:
    """Lights close enough to be run by one controller."""
    groups = []
    for light in lights:
        near = [g for g in groups if _distance(g, [light]) <= config.SAME_INTERSECTION_M]
        others = [g for g in groups if not any(g is n for n in near)]
        groups = others + [sum(near, []) + [light]]
    return groups


def _distance(a: list[LightLogs], b: list[LightLogs]) -> float:
    return min(metres_between(p, q) for p in a for q in b)


class _Logs:
    """Logs taken together: one stretch of one day, or several that follow the same pattern."""

    def __init__(self, lights: list[LightLogs]) -> None:
        self.lights = lights
        times = sorted(o.at_ms for light in lights for o in light.observations)
        self.windows = _windows(times)
        self.prior = config.common_cycles(Period.of(second_of_day(times[0])))

    @functools.cached_property
    def scores(self) -> CycleScores:
        return cycle_estimator.score(self.lights, self.prior)

    @property
    def is_settled(self) -> bool:
        return self.scores.confidence >= config.SETTLED

    def __add__(self, other: "_Logs") -> "_Logs":
        merged = {}
        for light in self.lights + other.lights:
            known = merged.get(light.light_id)
            seen = (known.observations if known else ()) + light.observations
            merged[light.light_id] = dataclasses.replace(
                known or light, observations=tuple(sorted(seen, key=lambda o: o.at_ms)))
        return _Logs(list(merged.values()))

    def support(self, cycle: int) -> float:
        """How much better this cycle explains the logs than cycles do on average."""
        return self.scores.cycles.get(cycle, 0.0) / self.prior.get(cycle, 1.0)

    def same_as(self, other: "_Logs") -> float:
        """Whether both follow the same pattern, as the logarithm of the odds."""
        return ((self + other).scores.log_evidence - self.scores.log_evidence - other.scores.log_evidence
                + math.log(config.P_UNCHANGED / (1 - config.P_UNCHANGED)))

    def closeness(self, other: "_Logs") -> float:
        """How alike their days and hours are, as a logarithm. Tells apart patterns that fit equally well."""
        return math.log(max(config.applies_to(mine, theirs) for mine in self.windows for theirs in other.windows))


def _windows(times: list[int]) -> tuple[TimeWindow, ...]:
    by_kind = {}
    for at_ms in times:
        by_kind.setdefault(day_kind(at_ms), []).append(int(second_of_day(at_ms)))
    windows = []
    for day, seconds in by_kind.items():
        seconds.sort()
        start = seconds[0]
        for before, after in zip(seconds, seconds[1:]):
            if after - before > 2 * config.WINDOW_MARGIN_S:
                windows.append(TimeWindow(day, start, before))
                start = after
        windows.append(TimeWindow(day, start, seconds[-1]))
    return tuple(windows)


def _visits(intersection: list[LightLogs]) -> list[_Logs]:
    seen = sorted(((light, o) for light in intersection for o in light.observations), key=lambda s: s[1].at_ms)
    visits = [[seen[0]]]
    for before, after in zip(seen, seen[1:]):
        apart = (after[1].at_ms - before[1].at_ms > config.VISIT_GAP_MS
                 or day_of(after[1].at_ms) != day_of(before[1].at_ms))
        if apart:
            visits.append([after])
        else:
            visits[-1].append(after)

    def as_logs(visit) -> _Logs:
        by_light = {}
        for light, o in visit:
            by_light.setdefault(light.light_id, (light, []))[1].append(o)
        return _Logs([dataclasses.replace(light, observations=tuple(own)) for light, own in by_light.values()])

    return [as_logs(visit) for visit in visits]


def _patterns(visits: list[_Logs]) -> list[_Logs]:
    patterns = []
    for visit in visits:
        odds = [pattern.same_as(visit) for pattern in patterns]
        fitting = [i for i, o in enumerate(odds) if o > 0]
        if fitting:
            closest = max(fitting, key=lambda i: odds[i] + patterns[i].closeness(visit))
            patterns[closest] = patterns[closest] + visit
        else:
            patterns.append(visit)
    return patterns


def _informed(pattern: _Logs, others: list[_Logs], neighbours: list[list[_Logs]]) -> CycleScores:
    """The scores of a pattern given what is known around it.

    others: the light's other patterns
    neighbours: the patterns of each intersection nearby
    """
    prior = _shared_with(pattern.prior, [max(near, key=lambda p: p.closeness(pattern)) for near in neighbours])
    if not pattern.is_settled:
        for other in others:
            if other.is_settled:
                prior = _leaning_to(prior, other.scores.best, _probability(other.same_as(pattern)))
    return pattern.scores if prior == pattern.prior else cycle_estimator.score(pattern.lights, prior)


def _probability(log_odds: float) -> float:
    """Written so that math.exp never overflows, however unlikely."""
    if log_odds >= 0:
        return 1 / (1 + math.exp(-log_odds))
    odds = math.exp(log_odds)
    return odds / (1 + odds)


def _shared_with(prior: dict[int, float], neighbours: list[_Logs]) -> dict[int, float]:
    """[prior], given what the logs around suggest.

    Intersections nearby often share a cycle, so each is taken to run either that one or its own. They help
    each other even when none is settled yet.
    """
    if not neighbours:
        return prior
    follows = config.P_FOLLOWS
    shared = {
        cycle: p * math.prod(follows * neighbour.support(cycle) + 1 - follows for neighbour in neighbours)
        for cycle, p in prior.items()
    }
    total = sum(shared.values())
    return {cycle: follows * shared[cycle] / total + (1 - follows) * p for cycle, p in prior.items()}


def _leaning_to(prior: dict[int, float], cycle: int, p: float) -> dict[int, float]:
    return {c: (1 - p) * prior.get(c, 0.0) + (p if c == cycle else 0.0) for c in [*prior, cycle]}


def _describe(pattern: _Logs, scores: CycleScores) -> dict[str, CyclePattern]:
    """The pattern as each of its lights shows it, by light id."""
    timings = cycle_estimator.timings(pattern.lights, scores.best, scores.same_start_every_day)
    ranked = sorted(scores.cycles.items(), key=lambda c: c[1], reverse=True)[:config.OPTIONS_KEPT]
    result = {}
    for light in pattern.lights:
        timing = timings[light.light_id]
        result[light.light_id] = CyclePattern(
            windows=pattern.windows,
            cycle_seconds=scores.best,
            confidence=scores.confidence,
            options=tuple(CycleOption(cycle, p) for cycle, p in ranked),
            green_start=timing.start,
            green_length=timing.length,
            start_seen=any(
                isinstance(o, SetOff) or isinstance(o, Seen) and (o.countdown is not None if o.is_red else o.changed)
                for o in light.observations),
            green_measured=any(
                isinstance(o, Seen) and (o.changed if o.is_red else o.countdown is not None)
                for o in light.observations),
            same_start_every_day=scores.same_start_every_day,
            logs=len(light.observations),
            days=len({day_of(o.at_ms) for o in light.observations}),
            last_day=timing.day,
            last_log_ms=max(o.at_ms for o in light.observations),
            next_green=cycle_estimator.next_green(
                light.light_id, timings, scores.best, scores.same_start_every_day),
        )
    return result
