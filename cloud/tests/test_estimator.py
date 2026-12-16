"""The estimation itself. pattern_cases.txt holds simulated logs and what the first version, in Kotlin, found in them.
After a deliberate change to the model, its `pattern` rows have to be updated.
"""

import math
import pathlib
import random
import re
import unittest

import numpy as np

from estimator import config, cycle_estimator, pattern_finder
from estimator.model import (
    METRES_PER_DEGREE, CyclePattern, DayKind, Green, LightLogs, Seen, SetOff, day_kind, day_of, second_of_day,
)

CASES = pathlib.Path(__file__).with_name("pattern_cases.txt")
LATITUDE, LONGITUDE = 36.0145, 129.3255
MONDAY_MS = 1_796_569_200_000  # midnight on Monday 7 December 2026, in Korea


def at(day: int, hour: int, minute: float = 0.0) -> int:
    """[day] 0 is a Monday, 5 a Saturday, 6 a Sunday, 7 the next Monday."""
    return MONDAY_MS + (day * 24 + hour) * 3_600_000 + int(minute * 60_000)


def logs(observations, id_="light", east=0.0, length=18.0) -> LightLogs:
    longitude = LONGITUDE + east / (METRES_PER_DEGREE * math.cos(math.radians(LATITUDE)))
    return LightLogs(id_, LATITUDE, longitude, length, tuple(sorted(observations, key=lambda o: o.at_ms)))


def patterns_of(observations) -> tuple[CyclePattern, ...]:
    return pattern_finder.find([logs(observations)])["light"].patterns


class SimulatedLight:
    """A real light, and what the app would log of it. [start] is in seconds after midnight, every day."""

    def __init__(self, cycle, start, green, seed=0):
        self.cycle, self.start, self.green, self.random = cycle, start, green, random.Random(seed)

    def phase(self, ms):
        return (second_of_day(ms) - self.start) % self.cycle

    def cross(self, ms):
        """The log of someone reaching the kerb at [ms] and crossing as soon as they can."""
        if self.phase(ms) < self.green - 5:
            return Green(ms)
        turned = ms + int((self.cycle - self.phase(ms)) * 1000)
        return SetOff(turned + 500 + self.random.randrange(3_500), ms)

    def visit(self, day, hour):
        """Someone crossing back and forth for about 40 minutes."""
        return [self.cross(at(day, hour, minute)) for minute in (0.0, 5.2, 9.1, 17.7, 26.3, 38.9)]


def read_cases():
    """(name, lights, the expected `pattern` rows) of each case."""
    cases = []
    for row in (line.split("\t") for line in CASES.read_text(encoding="utf-8").splitlines()):
        kind = row[0]
        if kind == "case":
            cases.append((row[1], [], []))
            continue
        _, lights, expected = cases[-1]
        if kind == "light":
            lights.append((row[1], float(row[2]), float(row[3]), []))
        elif kind == "SET_OFF":
            lights[-1][3].append(SetOff(int(row[1]), int(row[2])))
        elif kind == "GREEN":
            lights[-1][3].append(Green(int(row[1])))
        elif kind == "TAP":
            countdown = int(row[3]) if row[3] else None
            lights[-1][3].append(Seen(int(row[1]), row[2] == "red", countdown, row[4] == "changed"))
        elif kind == "pattern":
            expected.append(row[1:])
        else:
            raise ValueError(kind)
    return [(name, [logs(seen, id_, east, length) for id_, east, length, seen in lights], expected)
            for name, lights, expected in cases]


class SameAsBeforeTest(unittest.TestCase):
    def test_finds_the_patterns_the_first_version_found(self):
        cases = read_cases()
        self.assertGreaterEqual(len(cases), 11)
        for name, lights, expected in cases:
            with self.subTest(name):
                found = pattern_finder.find(lights)
                actual = [(light.light_id, p) for light in lights for p in found[light.light_id].patterns]
                self.assertEqual([row[0] for row in expected], [id_ for id_, _ in actual])
                for row, (_, pattern) in zip(expected, actual):
                    self.assert_same(row, pattern)

    def assert_same(self, row, p):
        (_, cycle, confidence, start, start_margin, green, green_margin, measured, same_start, count, days,
         last_day, last_log, windows, options) = row
        self.assertEqual(int(cycle), p.cycle_seconds)
        self.assertEqual((float(start), float(start_margin)), (p.green_start.seconds, p.green_start.margin))
        self.assertEqual((float(green), float(green_margin)), (p.green_length.seconds, p.green_length.margin))
        self.assertEqual(measured == "true", p.green_measured)
        self.assertEqual([int(v) for v in (count, days, last_day, last_log)],
                         [p.logs, p.days, p.last_day, p.last_log_ms])
        self.assertEqual(windows, ",".join(f"{w.day.value}:{w.start}:{w.end}" for w in p.windows))
        self.assertAlmostEqual(float(confidence), p.confidence, delta=2e-6)
        self.assertAlmostEqual(float(same_start), p.same_start_every_day, delta=2e-6)
        wanted = [option.split(":") for option in options.split(",")]
        self.assertEqual([int(seconds) for seconds, _ in wanted], [o.seconds for o in p.options])
        for (_, probability), option in zip(wanted, p.options):
            self.assertAlmostEqual(float(probability), option.probability, delta=2e-6)


class PatternFinderTest(unittest.TestCase):
    def setUp(self):
        self.evening = SimulatedLight(120, 14, 28, seed=1)

    def assert_start(self, expected, pattern, within=4):
        half = pattern.cycle_seconds / 2
        error = (pattern.green_start.seconds - expected + half) % (2 * half) - half
        self.assertLessEqual(abs(error), within, pattern.green_start)

    def single(self, patterns):
        self.assertEqual(1, len(patterns))
        return patterns[0]

    def test_one_visit_gives_one_pattern(self):
        pattern = self.single(patterns_of(self.evening.visit(6, 19)))
        self.assertGreaterEqual(pattern.confidence, config.SETTLED)
        self.assertEqual(120, pattern.cycle_seconds)
        self.assert_start(14, pattern)
        self.assertEqual([DayKind.SUNDAY], [w.day for w in pattern.windows])
        self.assertEqual((6, 1), (pattern.logs, pattern.days))
        self.assertAlmostEqual(config.P_UNCHANGED, pattern.same_start_every_day, places=6)  # assumed after one day
        self.assertFalse(pattern.green_measured)

    def test_contradicting_logs_of_another_day_become_their_own_pattern(self):
        sunday = self.evening.visit(6, 19)
        alone = self.single(patterns_of(sunday))
        weekday, first = patterns_of(sunday + SimulatedLight(160, 90, 30, seed=2).visit(8, 19))
        self.assertEqual(alone, first)
        self.assertEqual(160, weekday.cycle_seconds)
        self.assert_start(90, weekday)
        self.assertEqual([DayKind.WEEKDAY], [w.day for w in weekday.windows])

    def test_contradicting_logs_at_another_hour_become_their_own_pattern(self):
        patterns = patterns_of(self.evening.visit(6, 19) + SimulatedLight(100, 60, 25, seed=3).visit(6, 12))
        self.assertEqual({100, 120}, {p.cycle_seconds for p in patterns})
        self.assertTrue(all(p.confidence >= config.SETTLED and len(p.windows) == 1 for p in patterns))

    def test_agreeing_logs_join_and_show_that_the_start_repeats(self):
        same_evening = self.single(patterns_of(self.evening.visit(6, 19) + self.evening.visit(13, 19)))
        self.assertEqual((12, 2), (same_evening.logs, same_evening.days))
        self.assertGreater(same_evening.same_start_every_day, 0.99)
        on_tuesday_too = self.single(patterns_of(self.evening.visit(6, 19) + self.evening.visit(8, 19)))
        self.assertEqual({DayKind.SUNDAY, DayKind.WEEKDAY}, {w.day for w in on_tuesday_too.windows})

    def test_logs_that_contradict_nothing_join_at_any_hour_of_any_day(self):
        sunday = self.evening.visit(6, 19)
        for day, hour in ((1, 8), (3, 13), (5, 23), (6, 3)):
            with self.subTest(day=day, hour=hour):
                one = self.evening.cross(at(7 + day, hour, 4.0))
                self.assertEqual(7, self.single(patterns_of(sunday + [one])).logs)

    def test_later_logs_go_where_they_fit(self):
        mornings = SimulatedLight(160, 90, 30, seed=2)
        patterns = patterns_of(self.evening.visit(6, 19) + mornings.visit(8, 8) + mornings.visit(9, 8)
                               + self.evening.visit(13, 19))
        self.assertEqual({120: 12, 160: 12}, {p.cycle_seconds: p.logs for p in patterns})

    def test_same_cycle_starting_at_other_seconds_is_one_pattern_that_does_not_repeat(self):
        shifted = SimulatedLight(120, 75, 28, seed=4)
        pattern = self.single(patterns_of(self.evening.visit(6, 19) + shifted.visit(13, 19)))
        self.assertEqual(120, pattern.cycle_seconds)
        self.assertLess(pattern.same_start_every_day, 0.05)
        self.assert_start(75, pattern)

    def test_one_odd_log_does_not_split_a_pattern(self):
        then = at(13, 19, 8.0)
        middle_of_red = then + int((75 - self.evening.phase(then)) % 120 * 1000)
        pattern = self.single(patterns_of(
            self.evening.visit(6, 19) + [SetOff(middle_of_red, middle_of_red - 20_000)]))
        self.assertEqual(120, pattern.cycle_seconds)
        self.assertGreaterEqual(pattern.confidence, config.SETTLED)

    def test_changed_plan_is_kept_apart_the_newer_one_first(self):
        patterns = patterns_of(self.evening.visit(6, 19) + SimulatedLight(150, 40, 30, seed=5).visit(27, 19))
        self.assertEqual([150, 120], [p.cycle_seconds for p in patterns])

    def test_lights_of_one_intersection_share_their_cycle(self):
        beside = SimulatedLight(120, 70, 28, seed=6)

        def once(id_, east):
            return logs([beside.cross(at(6, 19, 12.0))], id_, east)
        found = pattern_finder.find([logs(self.evening.visit(6, 19), "known"), once("beside", 30.0),
                                     once("down the road", 300.0), once("far", 2_000.0)])
        shared = self.single(found["beside"].patterns)
        self.assertEqual(120, shared.cycle_seconds)
        self.assertGreaterEqual(shared.confidence, config.SETTLED)

        def chance_of_120(id_):
            return next((o.probability for o in found[id_].patterns[0].options if o.seconds == 120), 0.0)
        self.assertGreater(chance_of_120("down the road"), 2 * chance_of_120("far"))
        # A neighbour is a hint, not a proof.
        self.assertLess(found["down the road"].patterns[0].confidence, config.SETTLED)

    def test_unsettled_neighbours_settle_each_other(self):
        def cross_twice(light, first, second):
            return [light.cross(at(7, 11, first)), light.cross(at(7, 11, second))]
        north = cross_twice(SimulatedLight(180, 5, 22, seed=7), 3.9, 36.9)
        south = cross_twice(SimulatedLight(180, 100, 19, seed=8), 46.0, 59.2)

        def find(metres_apart):
            found = pattern_finder.find([logs(north, "north"), logs(south, "south", metres_apart)])
            return {id_: self.single(cycle.patterns) for id_, cycle in found.items()}
        apart = find(2_000.0)
        self.assertEqual(self.single(patterns_of(north)), apart["north"])
        self.assertTrue(all(p.confidence < config.SETTLED for p in apart.values()))
        for pattern in find(150.0).values():
            self.assertGreaterEqual(pattern.confidence, config.SETTLED, pattern.options)
            self.assertEqual(180, pattern.cycle_seconds)

    def test_a_green_ends_before_the_next_light_starts(self):
        # A real crossroads: west and east start together, then north, then south. The logs are the app's.
        lights = next(lights for name, lights, _ in read_cases() if name == "a crossroads")

        def green(id_, among):
            return self.single(pattern_finder.find(among)[id_].patterns).green_length

        def alone(id_):
            return green(id_, [l for l in lights if l.light_id == id_])
        longest = 120 + 14 - 107 - config.CLEARANCE_S  # until west and east start again
        south = green("south", lights)
        self.assertLess(south.seconds, longest)
        self.assertLess(south.above, south.below)  # cut short, so it cannot be much longer
        self.assertGreater(alone("south").seconds, longest)
        self.assertLess(green("north", lights).margin, alone("north").margin)
        start_together = [l for l in lights if l.light_id in ("west", "east")]
        self.assertEqual(alone("east"), green("east", start_together))  # which is no limit

        found = pattern_finder.find(lights)
        for id_, others, seconds in (("west", ("north",), 64), ("south", ("east", "west"), 27)):
            next_green = self.single(found[id_].patterns).next_green
            self.assertEqual(others, next_green.light_ids)
            self.assertAlmostEqual(seconds, next_green.after.seconds, delta=4)

    def taps(self):
        """Taps on each change of a light that starts with [evening] and stays green for 35 s."""
        first = at(6, 19) + int((120 - self.evening.phase(at(6, 19))) * 1000)
        return [tap for green in range(first, first + 360_000, 120_000)
                for tap in (Seen(green + 800, False, changed=True), Seen(green + 35_900, True, changed=True))]

    def test_taps_measure_the_green(self):
        pattern = self.single(patterns_of(self.taps()))
        self.assertTrue(pattern.green_measured)
        self.assertAlmostEqual(35, pattern.green_length.seconds, delta=4)

    def test_a_tapped_end_outweighs_the_next_light(self):
        beside = SimulatedLight(120, 14 + 29, 22, seed=9).visit(6, 19)  # starts before the taps end
        found = pattern_finder.find([logs(self.taps(), "tapped"), logs(beside, "next", 20.0)])
        self.assertAlmostEqual(35, self.single(found["tapped"].patterns).green_length.seconds, delta=4)

    def test_lights_without_logs_are_left_out(self):
        self.assertEqual({}, pattern_finder.find([logs([])]))
        found = pattern_finder.find([logs(self.evening.visit(6, 19)), logs([], "empty")])
        self.assertEqual({"light"}, set(found))


class SameValuesInTheAppTest(unittest.TestCase):
    """CycleConfig.kt in the app repeats some values of config.py."""

    def test_the_app_has_the_same_values(self):
        kotlin = (CASES.parents[2] / "data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/cycle"
                  / "CycleConfig.kt").read_text(encoding="utf-8")
        app = {name: math.prod(float(factor.strip(" L").replace("_", "")) for factor in value.split("*"))
               for name, value in re.findall(r"const val (\w+) = ([-\w. *]+)", kotlin)}
        delays = np.arange(config.DELAY_MIN_S, config.DELAY_MAX_S, 0.01)
        reached = np.cumsum(cycle_estimator._delay_weight(delays))
        for name, share in (("DELAY_LOW_S", 0.05), ("DELAY_MIDDLE_S", 0.5), ("DELAY_HIGH_S", 0.95)):
            self.assertAlmostEqual(delays[np.searchsorted(reached, share * reached[-1])], app.pop(name), delta=0.05)
        del app["SUPERSEDED"]  # only the app needs it
        self.assertGreater(len(app), 10)
        for name, value in app.items():
            self.assertEqual(getattr(config, name), value, name)


class ModelTest(unittest.TestCase):
    def test_reads_the_clock_in_korea(self):
        ms = 1_797_156_007_416  # 13 December 2026, 19:00:07.416
        self.assertEqual(DayKind.SUNDAY, day_kind(ms))
        self.assertAlmostEqual(19 * 3600 + 7.416, second_of_day(ms), places=6)
        self.assertEqual(DayKind.WEEKDAY, day_kind(at(0, 0)))
        self.assertEqual(DayKind.SATURDAY, day_kind(at(5, 23, 59.0)))
        self.assertEqual(day_of(at(6, 0)), day_of(at(6, 23, 59.9)))

    def test_impossible_odds_do_not_overflow(self):
        self.assertEqual([0.0, 0.5, 1.0], [pattern_finder._probability(x) for x in (-5_000.0, 0.0, 5_000.0)])


if __name__ == "__main__":
    unittest.main()
