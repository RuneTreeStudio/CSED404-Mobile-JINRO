"""Run with: python3 -m unittest discover tools"""
import contextlib
import datetime
import io
import pathlib
import random
import sqlite3
import sys
import tempfile
import unittest
from unittest import mock

import estimate_cycles as ec

SUNDAY = datetime.datetime(2026, 12, 13, 19, 0, tzinfo=ec.KST)


class SimulatedLight:
    def __init__(self, cycle, onset, green, seed=0):
        self.cycle, self.onset, self.green, self.random = cycle, onset, green, random.Random(seed)

    def phase(self, t):
        return (ec.second_of_day(t) - self.onset) % self.cycle

    def cross(self, t):
        """What the app records for someone who reaches the kerb at [t] and crosses when allowed."""
        if self.phase(t) < self.green - 5:
            return ec.Obs(t, "GREEN")
        turned = t + self.cycle - self.phase(t)
        return ec.Obs(turned + self.random.uniform(0.5, 4), "SET_OFF", since=t)

    def changes(self, t, count):
        """Taps on each change from [t]: (time, red, countdown)."""
        t += self.cycle - self.phase(t)
        for _ in range(count):
            yield t + self.random.uniform(0.3, 2), False, None
            yield t + self.green + self.random.uniform(0.3, 2), True, None
            t += self.cycle


def light(obs, id_="a", x=0.0, length=18.0):
    return ec.Light(id_, id_, x, 0.0, length, tuple(sorted(obs, key=lambda o: o.t)))


def at(minutes, day=SUNDAY):
    return (day + datetime.timedelta(minutes=minutes)).timestamp()


class EstimateTest(unittest.TestCase):
    def solve(self, *lights):
        return ec.estimate_block(list(lights))

    def assertStart(self, estimate, light_, onset, within=4):
        _, (_, middle, _), _ = ec.timing(estimate, light_)
        error = (middle - onset + estimate.best / 2) % estimate.best - estimate.best / 2
        self.assertLessEqual(abs(error), within)

    def test_crossings_only_recover_the_cycle_without_confident_mistakes(self):
        right = undetermined = 0
        for seed in range(16):
            rng = random.Random(seed)
            cycle = rng.choice([100, 120, 140, 150, 160, 180])
            sim = SimulatedLight(cycle, rng.randrange(cycle), 28, seed)
            crossed = light([sim.cross(at(m)) for m in (0, 5.2, 9.1, 17.7, 26.3, 38.9)])
            [(found, _)] = self.solve(crossed)
            if not found.determined:
                undetermined += 1
            elif found.best == cycle:
                right += 1
                self.assertStart(found, crossed, sim.onset)
        wrong = 16 - right - undetermined
        self.assertGreaterEqual(right, 11, f"{right} right, {undetermined} undetermined, {wrong} wrong")
        self.assertLessEqual(wrong, 1)

    def test_tapping_changes_measures_the_green(self):
        for seed in range(10):
            sim = SimulatedLight(150, 37, 41, seed)
            tapped = light(ec.observations(list(sim.changes(at(0), 3)), []))
            [(found, _)] = self.solve(tapped)
            self.assertTrue(found.determined, found.cycles)
            self.assertEqual(150, found.best)
            self.assertStart(found, tapped, 37)
            _, _, (low, middle, high) = ec.timing(found, tapped)
            self.assertLessEqual(abs(middle - 41), 4)
            self.assertTrue(ec.end_was_seen(tapped))

    def test_countdown_gives_the_end_of_green(self):
        sim = SimulatedLight(120, 10, 40)
        start = at(0) + (10 - ec.second_of_day(at(0))) % 120
        obs = [sim.cross(at(m)) for m in (3.5, 8.3, 21.4)] + [ec.Obs(start + 12, "TAP", red=False, countdown=28)]
        counted = light(obs)
        [(found, _)] = self.solve(counted)
        _, _, (_, middle, _) = ec.timing(found, counted)
        self.assertLessEqual(abs(middle - 40), 4)

    def test_one_crossing_settles_nothing(self):
        sim = SimulatedLight(120, 10, 30)
        [(found, _)] = self.solve(light([sim.cross(at(1))]))
        self.assertFalse(found.determined)

    def test_a_missed_green_does_not_hide_the_cycle(self):
        sim = SimulatedLight(120, 10, 25)
        obs = [sim.cross(at(m)) for m in (1, 6.4, 11.1, 19.8, 30.6)]
        late = sim.cross(at(40.5))
        obs.append(ec.Obs(late.t + 120, "SET_OFF", since=late.since or late.t))  # waited through a green
        [(found, _)] = self.solve(light(obs))
        self.assertEqual(120, found.best)
        self.assertTrue(found.determined)

    def test_a_settled_neighbour_helps_but_does_not_decide(self):
        near, far = SimulatedLight(120, 10, 28), SimulatedLight(120, 50, 28)
        known = light([near.cross(at(m)) for m in (0, 5.2, 9.1, 17.7, 26.3, 38.9)])
        unknown = light([far.cross(at(12))], "b", x=300.0)
        (_, _), (found, alone) = self.solve(known, unknown)
        self.assertGreater(found.cycles[120], alone.cycles[120])
        self.assertFalse(found.determined)

    def test_kinds_of_day_and_distant_hours_are_kept_apart(self):
        monday = SUNDAY + datetime.timedelta(days=1)
        obs = [ec.Obs(at(m, d), "GREEN") for d in (SUNDAY, monday) for m in (0, 10)] + [ec.Obs(at(-600), "GREEN")]
        found = [(kind, len(part[0].obs)) for kind, _, _, part in ec.blocks([light(obs)])]
        self.assertCountEqual([("Sunday", 1), ("Sunday", 2), ("weekday", 2)], found)

    def test_days_may_start_at_different_seconds(self):
        next_week = SUNDAY + datetime.timedelta(days=7)
        first, second = SimulatedLight(120, 10, 28, 1), SimulatedLight(120, 75, 28, 2)
        both = light([first.cross(at(m)) for m in (0, 5.2, 9.1, 17.7, 26.3)]
                     + [second.cross(at(m, next_week)) for m in (0, 5.2, 9.1, 17.7, 26.3)])
        [(found, _)] = self.solve(both)
        self.assertEqual(120, found.best)
        self.assertStart(found, both, 75)


class ObservationsTest(unittest.TestCase):
    def test_taps_overrule_the_walk(self):
        self.assertEqual(["SET_OFF"], [o.kind for o in ec.observations([], [(100, 110, 40)])])
        self.assertEqual(["GREEN"], [o.kind for o in ec.observations([], [(100, 110, 0)])])
        self.assertEqual(["GREEN"], [o.kind for o in ec.observations([], [(200, 210, 150)])])
        green_while_waiting = ec.observations([(90, False, None)], [(100, 110, 40)])
        self.assertEqual(["TAP", "GREEN"], [o.kind for o in green_while_waiting])
        red_while_crossing = ec.observations([(105, True, None)], [(100, 110, 40)])
        self.assertEqual(["TAP"], [o.kind for o in red_while_crossing])


class DatabaseTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = pathlib.Path(folder.name) / "copy.sqlite"
        db = sqlite3.connect(self.path)
        db.executescript("""
            CREATE TABLE crossings (id TEXT, latA REAL, lonA REAL, latB REAL, lonB REAL);
            CREATE TABLE traffic_lights (id INTEGER, crossingId TEXT);
            CREATE TABLE traffic_light_points (crossingId TEXT, datetime INTEGER, isRed INTEGER, counterValue TEXT);
            CREATE TABLE inferred_greens (crossingId TEXT, datetime INTEGER, endDatetime INTEGER, waitDurationMs INTEGER);
            INSERT INTO crossings VALUES ('near', 36.0100, 129.3, 36.0102, 129.3), ('north', 36.0130, 129.3, 36.0132, 129.3);
            INSERT INTO traffic_lights VALUES (1, 'near');
        """)
        sim = SimulatedLight(120, 10, 28)
        for m in (0, 5.2, 9.1, 17.7, 26.3, 38.9):
            o = sim.cross(at(m))
            db.execute("INSERT INTO inferred_greens VALUES ('near', ?, ?, ?)",
                       (o.t * 1000, o.t * 1000 + 9000, (o.t - o.since) * 1000 if o.since else 0))
        db.commit()
        db.close()

    def run_main(self, *args):
        out = io.StringIO()
        with mock.patch.object(sys, "argv", ["estimate_cycles.py", str(self.path), *args]):
            with contextlib.redirect_stdout(out):
                ec.main()
        return out.getvalue()

    def test_distances_do_not_depend_on_latitude(self):
        replay = self.path.with_suffix(".txt")
        replay.write_text("REPLAY 2026-12-13 19:12:50 north A_TO_B wait 30 s, confidence 0,70\n")
        near, north = ec.read_lights(self.path, replay)
        self.assertAlmostEqual(334, ec.math.dist((near.x, near.y), (north.x, north.y)), delta=2)
        self.assertAlmostEqual(22, near.length, delta=1)

    def test_report_and_prediction(self):
        report = self.run_main("--predict", "2026-12-20 19:00")
        self.assertIn("Cycle: 120 s", report)
        self.assertRegex(report, r"Expected greens from 2026-12-20 19:00:\n    Feu n° 1 \(±\d s\): 19:00:\d\d 19:02:\d\d")
        self.assertIn("Nothing to predict", self.run_main("--predict", "2026-12-21 19:00"))  # a Monday

    def test_unmerged_database_is_refused(self):
        pathlib.Path(f"{self.path}-wal").write_bytes(b"pending")
        with self.assertRaises(SystemExit):
            ec.read_lights(self.path)


if __name__ == "__main__":
    unittest.main()
