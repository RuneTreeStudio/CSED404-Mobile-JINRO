"""Run with: python3 -m unittest discover tools

cycle_cases.txt holds simulated logs and their estimates. The app's port is tested against it too, so
both must be updated together: python3 tools/test_estimate_cycles.py --write-cases
"""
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

    def test_unsettled_neighbours_settle_each_other(self):
        monday = SUNDAY + datetime.timedelta(hours=16)  # 11:00
        north, south = SimulatedLight(180, 5, 22, 1), SimulatedLight(180, 100, 19, 2)
        a = light([north.cross(at(m, monday)) for m in (3.9, 36.9)])
        b = light([south.cross(at(m, monday)) for m in (46, 59.2)], "b", x=150.0)
        for found, alone in self.solve(a, b):
            self.assertFalse(alone.determined)
            self.assertTrue(found.determined, found.cycles)
            self.assertEqual(180, found.best)
        self.assertEqual([None, None], [alone for _, alone in self.solve(a, ec.dataclasses.replace(b, x=2000.0))])

    def test_a_green_ends_before_the_next_light_starts(self):
        def turn(onset, id_, length):
            sim = SimulatedLight(120, onset, 22, onset)
            return light([sim.cross(at(m)) for m in (0, 5.2, 9.1, 17.7, 26.3)], id_, length=length)
        north, south, west = turn(78, "north", 18.0), turn(107, "south", 24.0), turn(14, "west", 30.0)

        def green(light_, *beside):
            return ec.timing(ec.estimate([light_, *beside], {120: 1.0}), light_)[2]
        self.assertLess(green(south, north, west)[1], 27 - ec.CLEARANCE_S)
        self.assertGreater(green(south)[1], 27 - ec.CLEARANCE_S)
        self.assertLess(green(north, south, west)[2], green(north)[2])
        together = turn(14, "east", 18.0)
        self.assertEqual(green(together), green(together, west))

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


CASES = pathlib.Path(__file__).parent / "cycle_cases.txt"


def shared_cases():
    """Single-day logs: across days, the app's model is richer than the script's."""
    for seed, (cycle, green, length) in enumerate([(120, 28, 18.0), (150, 41, 26.0), (180, 33, 30.0), (100, 24, 15.0)]):
        a, b = SimulatedLight(cycle, 17, green, seed), SimulatedLight(cycle, 70, green, seed + 10)
        walked = light([a.cross(at(m)) for m in (0, 5.2, 9.1, 17.7, 26.3)], length=length)
        beside = light([b.cross(at(m)) for m in (2.1, 13.4)], "b", x=30.0, length=length)
        yield f"walks at two lights, {cycle} s", [walked, beside]
    sim = SimulatedLight(150, 37, 41, 5)
    yield "taps on each change", [light(ec.observations(list(sim.changes(at(0), 2)), []))]
    sim = SimulatedLight(120, 10, 40, 6)
    start = at(0) + (10 - ec.second_of_day(at(0))) % 120
    yield "countdowns", [light([sim.cross(at(3.5)), ec.Obs(start + 12, "TAP", red=False, countdown=28),
                                ec.Obs(start + 360 + 70, "TAP", red=True, countdown=50)])]
    yield "one crossing", [light([SimulatedLight(120, 10, 30, 7).cross(at(1))])]


def format_case(name, lights):
    lights = [ec.dataclasses.replace(l, obs=tuple(
        ec.dataclasses.replace(o, t=round(o.t, 3), since=round(o.since, 3)) for o in l.obs)) for l in lights]
    found = ec.estimate(lights, ec.cycle_prior(lights[0].obs[0].t))
    lines = ec.format_logs(name, lights)
    lines.append(f"cycle\t{found.best}\t{found.confidence:.4f}")
    for l in lights:
        _, (_, onset, _), (_, green, _) = ec.timing(found, l)
        lines.append(f"timing\t{l.id}\t{onset % found.best}\t{green}")
    return "\n".join(lines) + "\n"


class SharedCasesTest(unittest.TestCase):
    def test_estimates_have_not_changed(self):
        self.assertEqual(CASES.read_text(encoding="utf-8"), "".join(format_case(*case) for case in shared_cases()))


class ObservationsTest(unittest.TestCase):
    def test_taps_overrule_the_walk(self):
        self.assertEqual(["SET_OFF"], [o.kind for o in ec.observations([], [(100, 110, 40)])])
        self.assertEqual(["GREEN"], [o.kind for o in ec.observations([], [(100, 110, 0)])])
        self.assertEqual(["GREEN"], [o.kind for o in ec.observations([], [(300, 310, 250)])])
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

    def test_export_has_the_logs_but_not_the_place(self):
        file = self.path.with_suffix(".logs")
        self.run_main("--export", str(file))
        rows = [line.split("\t") for line in file.read_text(encoding="utf-8").splitlines()]
        self.assertEqual(["light", "Feu n° 1", "0.0", "0.0", "22.3"], rows[1])
        self.assertEqual(6, len(rows[2:]))
        self.assertLessEqual({row[0] for row in rows[2:]}, {"SET_OFF", "GREEN"})

    def test_unmerged_database_is_refused(self):
        pathlib.Path(f"{self.path}-wal").write_bytes(b"pending")
        with self.assertRaises(SystemExit):
            ec.read_lights(self.path)


if __name__ == "__main__":
    if "--write-cases" in sys.argv:
        CASES.write_text("".join(format_case(*case) for case in shared_cases()), encoding="utf-8", newline="\n")
    else:
        unittest.main()
