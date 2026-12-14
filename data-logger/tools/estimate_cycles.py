#!/usr/bin/env python3
"""Estimate the cycle of logged pedestrian lights from a copy of the app's database.

Usage: python3 tools/estimate_cycles.py field-data.sqlite [--replay replay.txt]
                                        [--predict "2026-12-20 19:00" [--minutes 10]]
                                        [--export logs.txt]

  --replay   output of RecordedWalkTest, to add crossings the app missed
  --predict  also list the expected greens from that time (only for the same kind of day and hour)
  --export   only write the logs for CycleEstimatorTest.realLogs, which runs the app's own estimation on them

Every possible cycle is scored by how well it explains the logs, starting from how common it is in
real signal plans. Lights within 60 m of each other are taken as one intersection with one cycle, and
intersections within 600 m pool what their logs say, since neighbours often share theirs.
Weekdays, Saturdays and Sundays are kept apart, and so are distant times of day, since signal plans
change with both. Public holidays are not recognised.

The database holds location data: keep it, and the output, out of the repo.
"""
import argparse
import collections
import dataclasses
import datetime
import math
import pathlib
import re
import sqlite3

LAT_M = 111_320.0
LON_M = LAT_M * math.cos(math.radians(36.03))  # one scale for all of Pohang, so distances are right

KST = datetime.timezone(datetime.timedelta(hours=9))

# How many of Incheon's ~3,200 signal controllers run each cycle (s), from the police file
# https://www.data.go.kr/data/15095520/fileData.do (as of 2024-12-31; rare values left out).
# Pohang publishes no timings. This ranks possibilities; it does not prove one.
CYCLES = {
    "morning": {
        75: 7, 80: 26, 85: 14, 90: 83, 100: 190, 105: 5, 110: 167, 120: 292, 130: 208, 135: 10, 140: 272,
        150: 618, 160: 584, 170: 320, 180: 292, 190: 19, 200: 64, 210: 8, 220: 27, 240: 6,
    },
    "day": {
        70: 13, 80: 36, 85: 32, 90: 99, 95: 13, 100: 223, 105: 5, 110: 212, 120: 311, 130: 219, 135: 62,
        140: 514, 150: 660, 160: 412, 165: 5, 170: 237, 180: 75, 190: 71, 200: 5, 210: 9,
    },
    "evening": {
        75: 7, 80: 28, 85: 28, 90: 71, 95: 7, 100: 190, 105: 5, 110: 159, 120: 318, 130: 156, 135: 13,
        140: 307, 150: 623, 160: 602, 170: 224, 180: 316, 190: 77, 200: 61, 220: 16,
    },
}
MORNING, EVENING = range(7, 10), range(17, 21)  # hours

SAME_INTERSECTION_M = 60
COORDINATED_M = 600
P_FOLLOWS = 0.6  # runs the cycle shared around it. In Incheon, 56% of adjacent controllers have the same one
BLOCK_GAP_S = 3600  # logs further apart in the day may belong to different plans

# People set off a little after the light changes. Late is common, early is not.
DELAY_MEAN_S, DELAY_SD_S, DELAY_MIN_S, DELAY_MAX_S = 2.0, 2.5, -1.5, 12.0
ARRIVAL_S = 3  # the light may still have been green as they came to a stop
P_OUTLIER = 0.05  # crossed on red, or the app was wrong
P_MISSED_GREEN = 0.05  # waited through a green without noticing
P_AT_CHANGE = 0.7  # a tap that differs from the one before was made as the light changed
COUNTDOWN_SD_S = 1.5
MAX_RED_WAIT_S = 200  # as SensingConfig.MAX_RED_WAIT_MS
CHANGE_WITHIN_S = 240

# How long greens last, fitted on the 7,737 crossings whose length and green 14 other cities publish:
# https://www.data.go.kr/data/15028201/standard.do (as of December 2026).
GREEN_BASE_S, GREEN_PER_METRE_S = 12.0, 0.6
SHORTER_FALLOFF_S, LONGER_FALLOFF_S = 3.0, 6.0
MIN_GREEN_S = 7

# The lights of one intersection are green in turn, except those that start together
TOGETHER_S = 6
CLEARANCE_S = 3  # from the end of one to the start of the next: the shortest yellow, a guess
P_OVERLAP = 0.05  # greens that start apart and still overlap, a guess
CONFIDENT = 0.9


@dataclasses.dataclass(frozen=True)
class Obs:
    """Something seen at a light at [t], in epoch seconds.

    kind: SET_OFF  set off at t after waiting since [since]: it turned green just before
          GREEN    green at t, for a crossing walked without waiting
          TAP      the user saw [red] at t, with [countdown] s left if they entered it
    """

    t: float
    kind: str
    since: float = 0.0
    red: bool = False
    countdown: int | None = None
    changed: bool = False  # the tap before it, a moment ago, was the other colour


@dataclasses.dataclass(frozen=True)
class Light:
    id: str
    name: str
    x: float
    y: float
    length: float
    obs: tuple


@dataclasses.dataclass
class Estimate:
    lights: list
    cycles: dict  # cycle -> probability
    per_light: dict  # light id -> {(date, onset second of the cycle, green length): probability}

    @property
    def best(self):
        return max(self.cycles, key=self.cycles.get)

    @property
    def confidence(self):
        return self.cycles[self.best]

    @property
    def determined(self):
        return self.confidence >= CONFIDENT


def local(t):
    return datetime.datetime.fromtimestamp(t, KST)


def second_of_day(t):
    at = local(t)
    return at.hour * 3600 + at.minute * 60 + at.second + at.microsecond / 1e6


def day_type(t):
    return {5: "Saturday", 6: "Sunday"}.get(local(t).weekday(), "weekday")


def cycle_prior(t):
    hour = local(t).hour
    counts = CYCLES["morning" if hour in MORNING else "evening" if hour in EVENING else "day"]
    total = sum(counts.values())
    return {cycle: n / total for cycle, n in counts.items()}


# --- How likely an observation is ---------------------------------------------------------------

def _delay_weight(e):
    return math.exp(-(((e - DELAY_MEAN_S) / DELAY_SD_S) ** 2) / 2) if DELAY_MIN_S <= e <= DELAY_MAX_S else 0.0


_DELAY_TOTAL = sum(_delay_weight(i / 10) for i in range(-50, 200)) / 10


def delay_density(e):
    return _delay_weight(e) / _DELAY_TOTAL


def since_onset(t, onset, cycle):
    """Seconds since the last green began; slightly negative just before one."""
    e = (second_of_day(t) - onset) % cycle
    return e - cycle if e >= cycle + DELAY_MIN_S else e


def likelihood(obs, cycle, onset, green):
    e = since_onset(obs.t, onset, cycle)
    if obs.kind == "SET_OFF":
        red_seen = obs.t - e - (obs.since + ARRIVAL_S)
        fits = 1.0 if red_seen <= cycle - green + 0.001 else P_MISSED_GREEN  # rounding must not settle a tie
        return (1 - P_OUTLIER) * fits * delay_density(e) + P_OUTLIER / cycle
    is_green = 0 <= e < green
    if obs.kind == "GREEN":
        # When they arrived says nothing: it depends on the light they came from.
        return 1 - P_OUTLIER if is_green else P_OUTLIER

    matches = is_green != obs.red
    if obs.countdown is not None:
        left = (onset - second_of_day(obs.t)) % cycle if obs.red else green - e
        error = left - obs.countdown
        density = math.exp(-((error / COUNTDOWN_SD_S) ** 2) / 2) / (COUNTDOWN_SD_S * math.sqrt(2 * math.pi))
        return (1 - P_OUTLIER) * density * matches + P_OUTLIER / cycle
    if obs.changed:
        since_change = since_onset(obs.t, onset + green, cycle) if obs.red else e
        return (1 - P_OUTLIER) * (
            P_AT_CHANGE * delay_density(since_change) + (1 - P_AT_CHANGE) * matches / cycle
        ) + P_OUTLIER / cycle
    return 1 - P_OUTLIER if matches else P_OUTLIER


def green_prior(length, cycle):
    """How likely each green length is for a crossing this long, before looking at the logs."""
    usual = GREEN_BASE_S + GREEN_PER_METRE_S * length
    weights = {
        green: math.exp((green - usual) / SHORTER_FALLOFF_S if green < usual else (usual - green) / LONGER_FALLOFF_S)
        for green in range(MIN_GREEN_S, cycle - 5)
    }
    total = sum(weights.values())
    return {green: w / total for green, w in weights.items() if w / total > 1e-5}


# --- Estimation ---------------------------------------------------------------------------------

def explain(light, cycle):
    """The probability of everything seen at [light] with this cycle, and what it says of the timing.

    Each day has its own onset: only a cycle that divides 24 h can start at the same time every day,
    and that is something to check, not to assume.
    """
    by_date = collections.defaultdict(list)
    for obs in light.obs:
        by_date[local(obs.t).date()].append(obs)
    greens = green_prior(light.length, cycle)
    totals = {green: p for green, p in greens.items()}
    details = {}
    for date, seen in by_date.items():
        for green in greens:
            scores = {o: math.prod(likelihood(obs, cycle, o, green) for obs in seen) for o in range(cycle)}
            details[date, green] = scores
            totals[green] *= sum(scores.values()) / cycle
    evidence = sum(totals.values())
    timing = {}
    for (date, green), scores in details.items():
        total = sum(scores.values())
        for onset, score in scores.items():
            p = totals[green] / evidence * score / total
            if p > 1e-6:
                timing[date, onset, green] = p
    return evidence, timing


def explain_all(lights, cycles):
    return {cycle: [explain(light, cycle) for light in lights] for cycle in cycles}


def estimate(lights, prior, results=None):
    """[results] is what explain_all gave for the same lights, to try another prior without starting over."""
    results = results or explain_all(lights, prior)
    scores = {c: p * math.prod(evidence for evidence, _ in results[c]) for c, p in prior.items()}
    total = sum(scores.values())
    cycles = {c: s / total for c, s in scores.items()}
    best = max(cycles, key=cycles.get)
    return Estimate(lights, cycles, take_turns({l.id: timing for l, (_, timing) in zip(lights, results[best])}, best))


def take_turns(per_light, cycle):
    """Greens of one intersection take turns, so each has to end before the next one starts."""
    latest = {id_: max(date for date, _, _ in timing) for id_, timing in per_light.items()}
    starts = {id_: [0.0] * cycle for id_ in per_light}
    for id_, timing in per_light.items():
        for (date, onset, _), p in timing.items():
            if date == latest[id_]:
                starts[id_][onset] += p

    result = {}
    for id_, timing in per_light.items():
        chances = collections.defaultdict(lambda: 1.0)  # by green length
        for other in per_light:
            if other == id_ or latest[other] != latest[id_]:  # starts may move from one day to the next
                continue
            total = sum(starts[id_]) * sum(starts[other])
            apart = [sum(p * starts[other][(s + gap) % cycle] for s, p in enumerate(starts[id_]) if p) / total
                     for gap in range(cycle)]
            for green in {green for _, _, green in timing}:
                clash = sum(apart[TOGETHER_S + 1:min(cycle - TOGETHER_S, green + CLEARANCE_S)])
                chances[green] *= 1 - (1 - P_OVERLAP) * clash
        total = sum(p * chances[green] for (date, _, green), p in timing.items() if date == latest[id_])
        result[id_] = {key: p * chances[key[2]] / total for key, p in timing.items()}
    return result


def shared_prior(prior, neighbours):
    """[prior], given the estimates around. Each intersection runs either the cycle they share or its own."""
    support = {c: math.prod(P_FOLLOWS * e.cycles[c] / p + 1 - P_FOLLOWS for e in neighbours) for c, p in prior.items()}
    shared = {c: p * support[c] for c, p in prior.items()}
    total = sum(shared.values())
    return {c: P_FOLLOWS * shared[c] / total + (1 - P_FOLLOWS) * p for c, p in prior.items()}


def intersections(lights):
    groups = []
    for light in lights:
        near = [g for g in groups if any(math.dist((light.x, light.y), (o.x, o.y)) <= SAME_INTERSECTION_M for o in g)]
        groups = [g for g in groups if g not in near] + [sum(near, []) + [light]]
    return sorted(groups, key=lambda g: min(o.t for light in g for o in light.obs))


def blocks(lights):
    """Splits the logs into the kinds of day and the stretches of the day that may share a plan."""
    times = collections.defaultdict(set)
    for light in lights:
        for obs in light.obs:
            times[day_type(obs.t)].add(second_of_day(obs.t))
    for kind, seconds in times.items():
        ordered = sorted(seconds)
        edges = [0] + [i for i in range(1, len(ordered)) if ordered[i] - ordered[i - 1] > BLOCK_GAP_S] + [len(ordered)]
        for start, end in zip(edges, edges[1:]):
            first, last = ordered[start], ordered[end - 1]
            part = []
            for light in lights:
                obs = tuple(o for o in light.obs if day_type(o.t) == kind and first <= second_of_day(o.t) <= last)
                if obs:
                    part.append(dataclasses.replace(light, obs=obs))
            yield kind, first, last, part


def estimate_block(lights):
    """One estimate per intersection, with the one its own logs give if it has neighbours to learn from."""
    prior = cycle_prior(lights[0].obs[0].t)
    groups = intersections(lights)
    results = [explain_all(group, prior) for group in groups]
    alone = [estimate(group, prior, found) for group, found in zip(groups, results)]

    def near(a, b):
        return min(math.dist((p.x, p.y), (q.x, q.y)) for p in a for q in b) <= COORDINATED_M

    estimates = []
    for group, own, found in zip(groups, alone, results):
        neighbours = [e for e in alone if e is not own and near(e.lights, group)]
        if neighbours:
            estimates.append((estimate(group, shared_prior(prior, neighbours), found), own))
        else:
            estimates.append((own, None))
    return estimates


def spread(weights, share=0.9):
    """The range holding the middle [share] of the probability, and the middle itself."""
    ordered, total, marks, run = sorted(weights.items()), sum(weights.values()), [], 0.0
    targets = [(1 - share) / 2, 0.5, (1 + share) / 2]
    for value, weight in ordered:
        run += weight / total
        while targets and run >= targets[0] - 1e-9:
            marks.append(value)
            targets.pop(0)
    return marks + [ordered[-1][0]] * len(targets)


def timing(estimate_, light):
    """The latest day's green start as (low, middle, high) seconds of the cycle, and the green length."""
    weights = estimate_.per_light[light.id]
    cycle = estimate_.best
    latest = max(date for date, _, _ in weights)
    onsets, greens = collections.Counter(), collections.Counter()
    for (date, onset, green), p in weights.items():
        greens[green] += p
        if date == latest:
            onsets[onset] += p
    top = max(onsets, key=onsets.get)  # unroll the circle around the most likely value
    around = {top + (o - top + cycle // 2) % cycle - cycle // 2: p for o, p in onsets.items()}
    return latest, spread(around), spread(greens)


def end_was_seen(light):
    return any(o.kind == "TAP" and ((o.red and o.changed) or (not o.red and o.countdown is not None)) for o in light.obs)


# --- Reading the logs ---------------------------------------------------------------------------

def read_replay(path, default_date):
    pattern = re.compile(r"REPLAY (?:(\d{4}-\d\d-\d\d) )?(\d\d:\d\d:\d\d) (\S+) (?:A_TO_B|B_TO_A) wait (\d+) s")
    for match in pattern.finditer(path.read_text(encoding="utf-8")):
        date = match[1] or default_date
        if date is None:
            raise SystemExit("These REPLAY lines have no date; run RecordedWalkTest again.")
        at = datetime.datetime.fromisoformat(f"{date} {match[2]}").replace(tzinfo=KST)
        yield match[3], at.timestamp(), float(match[4])


def observations(taps, greens):
    """Turns one light's rows into observations. What the user tapped overrules what their walk suggests."""
    found, before = [], None
    for t, red, countdown in sorted(taps, key=lambda tap: tap[0]):
        changed = before is not None and before[1] != red and t - before[0] <= CHANGE_WITHIN_S
        digits = int(countdown) if countdown and countdown.isdigit() else None
        found.append(Obs(t, "TAP", red=red, countdown=digits, changed=changed))
        before = t, red
    for start, end, wait in greens:
        if any(red and start <= t <= end for t, red, _ in taps):
            continue  # crossed on red
        saw_green = any(not red and start - wait <= t < start for t, red, _ in taps)
        if 0 < wait <= MAX_RED_WAIT_S and not saw_green:
            found.append(Obs(start, "SET_OFF", since=start - wait))
        else:
            found.append(Obs(start, "GREEN"))
    return tuple(sorted(found, key=lambda o: o.t))


def read_lights(database, replay=None, replay_date=None):
    wal = pathlib.Path(f"{database}-wal")
    if wal.exists() and wal.stat().st_size:
        raise SystemExit(f"{wal.name} holds changes not yet in the database. Use a merged copy (VACUUM INTO).")
    if not database.exists():
        raise SystemExit(f"{database} does not exist.")
    connection = sqlite3.connect(f"{database.resolve().as_uri()}?mode=ro", uri=True)
    numbers = dict(connection.execute("SELECT crossingId, id FROM traffic_lights"))
    taps, greens = collections.defaultdict(list), collections.defaultdict(list)
    for id_, t, red, countdown in connection.execute(
        "SELECT crossingId, datetime, isRed, counterValue FROM traffic_light_points WHERE crossingId IS NOT NULL"
    ):
        taps[id_].append((t / 1000, bool(red), countdown))
    for id_, start, end, wait in connection.execute(
        "SELECT crossingId, datetime, endDatetime, waitDurationMs FROM inferred_greens"
    ):
        greens[id_].append((start / 1000, end / 1000, wait / 1000))
    for id_, start, wait in read_replay(replay, replay_date) if replay else ():
        if all(abs(start - known) > 10 for known, _, _ in greens[id_]):
            greens[id_].append((start, start + 5, wait))

    lights = []
    for id_ in sorted({*taps, *greens}, key=lambda i: numbers.get(i, math.inf)):
        obs = observations(taps[id_], greens[id_])
        row = connection.execute("SELECT latA, lonA, latB, lonB FROM crossings WHERE id = ?", (id_,)).fetchone()
        if not obs or row is None:
            continue
        ax, ay, bx, by = row[1] * LON_M, row[0] * LAT_M, row[3] * LON_M, row[2] * LAT_M
        name = f"Feu n° {numbers[id_]}" if id_ in numbers else id_
        lights.append(Light(id_, name, (ax + bx) / 2, (ay + by) / 2, math.dist((ax, ay), (bx, by)), obs))
    connection.close()
    return lights


def format_logs(name, lights):
    """The logs as text. cycle_cases.txt has the same format, which the app's tests read."""
    lines = [f"case\t{name}"]
    for light in lights:
        lines.append(f"light\t{light.name}\t{light.x:.1f}\t{light.y:.1f}\t{light.length:.1f}")
        for o in light.obs:
            seen = {"SET_OFF": [f"{o.since * 1000:.0f}"], "GREEN": [],
                    "TAP": ["red" if o.red else "green", "" if o.countdown is None else str(o.countdown),
                            "changed" if o.changed else ""]}[o.kind]
            lines.append("\t".join([o.kind, f"{o.t * 1000:.0f}", *seen]))
    return lines


# --- Report -------------------------------------------------------------------------------------

def clock(seconds):
    return f"{int(seconds // 3600) % 24:02d}:{int(seconds % 3600 // 60):02d}"


def expected_greens(estimate_, light, start, minutes):
    """(middle, plus or minus) of each green start from [start], as datetimes and seconds."""
    _, (low, middle, high), _ = timing(estimate_, light)
    midnight = start.replace(hour=0, minute=0, second=0, microsecond=0)
    from_s = (start - midnight).total_seconds()
    at = middle + math.ceil((from_s - middle) / estimate_.best) * estimate_.best
    while at < from_s + minutes * 60:
        yield midnight + datetime.timedelta(seconds=at), max(high - middle, middle - low)
        at += estimate_.best


def describe(estimate_, alone):
    names = ", ".join(light.name for light in estimate_.lights)
    ranked = sorted(estimate_.cycles.items(), key=lambda c: -c[1])
    lines = [f"\n{names}"]
    if not estimate_.determined:
        options = ", ".join(f"{c} s ({p:.0%})" for c, p in ranked[:4])
        lines.append(f"  Cycle: undetermined. Most likely: {options}")
        if alone:
            own = sorted(alone.cycles.items(), key=lambda c: -c[1])[:3]
            lines.append("  Without what its neighbours suggest: "
                         + ", ".join(f"{c} s ({p:.0%})" for c, p in own))
        return lines
    cycle = estimate_.best
    lines.append(f"  Cycle: {cycle} s (confidence {min(estimate_.confidence, 0.99):.0%})")
    for light in estimate_.lights:
        date, (low, middle, high), green = timing(estimate_, light)
        source = "measured" if end_was_seen(light) else "estimated: no end was seen"
        examples = [at for at, _ in expected_greens(
            estimate_, light, local(light.obs[0].t).replace(second=0, microsecond=0), 3 * cycle / 60)][:2]
        lines.append(
            f"  {light.name}: green starts {', '.join(f'{e:%H:%M:%S}' for e in examples)}… "
            f"(-{middle - low}/+{high - middle} s), lasts {green[0]}-{green[2]} s ({source})"
        )
        days = sorted({d for d, _, _ in estimate_.per_light[light.id]})
        if len(days) > 1:
            lines.append(f"    Start taken from {date}; seen on {len(days)} days")
    return lines


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("database", type=pathlib.Path)
    parser.add_argument("--replay", type=pathlib.Path)
    parser.add_argument("--replay-date", help="for REPLAY lines without a date, e.g. 2026-12-13")
    parser.add_argument("--predict", type=datetime.datetime.fromisoformat, metavar="DATETIME")
    parser.add_argument("--minutes", type=float, default=10)
    parser.add_argument("--export", type=pathlib.Path, metavar="FILE")
    args = parser.parse_args()

    lights = read_lights(args.database, args.replay, args.replay_date)
    if not lights:
        raise SystemExit("No logs linked to a crossing.")
    if args.export:
        x, y = lights[0].x, lights[0].y  # distances are all that matters, so the file says less about where
        moved = [dataclasses.replace(light, x=light.x - x, y=light.y - y) for light in lights]
        args.export.write_text("\n".join(format_logs("logs", moved)) + "\n", encoding="utf-8", newline="\n")
        return
    start = args.predict.replace(tzinfo=KST) if args.predict else None
    predicted = False
    for kind, first, last, part in blocks(lights):
        count = sum(len(light.obs) for light in part)
        print(f"\n=== {kind}, {clock(first)}-{clock(last)}: {count} logs at {len(part)} lights ===")
        for found, alone in estimate_block(part):
            print("\n".join(describe(found, alone)))
            if not (start and found.determined and day_type(start.timestamp()) == kind):
                continue
            at = second_of_day(start.timestamp())
            if not first - BLOCK_GAP_S <= at <= last + BLOCK_GAP_S:
                continue
            predicted = True
            print(f"  Expected greens from {start:%Y-%m-%d %H:%M}:")
            for light in found.lights:
                greens = list(expected_greens(found, light, start, args.minutes))
                print(f"    {light.name} (±{greens[0][1] if greens else 0} s): "
                      + " ".join(f"{at:%H:%M:%S}" for at, _ in greens))
    if start and not predicted:
        print(f"\nNothing to predict for {start:%A %H:%M}: no settled cycle on that kind of day and hour.")


if __name__ == "__main__":
    main()
