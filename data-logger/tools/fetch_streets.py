#!/usr/bin/env python3
"""Build app/src/main/assets/pohang_streets.tsv from OpenStreetMap (ODbL), for planning running routes.

Usage: python3 tools/fetch_streets.py [--input saved_overpass.json] [--output file.tsv]
Run tools/fetch_crossings.py first: the lights come from pohang_crossings.tsv, so that their ids match.

Two kinds of rows:
  N  lat  lon                                       a junction, numbered from 0 in the order of the file
  E  from  to  kind  crossingFrom  crossingTo  line  a street between two junctions
    kind:      PATH, STEPS, QUIET, MEDIUM or MAIN
    crossing…: how one crosses this street on foot at that end
               -     freely
               x     not at all: a large road without any crossing there, or a crossing set back at another junction
               n     at a crossing without a light
               id    at this light, as in pohang_crossings.tsv
    line:      the points in between, as "dLat,dLon" steps in 1e-5 degrees from the first junction
"""
import argparse
import collections
import json
import math
import pathlib
import urllib.parse
import urllib.request

BBOX = "35.95,129.30,36.12,129.45"
ENDPOINT = "https://overpass-api.de/api/interpreter"
QUERY = f"""[out:json][timeout:170];
way["highway"]({BBOX});
out body geom;"""
ASSETS = pathlib.Path(__file__).parent.parent / "app/src/main/assets"

KINDS = {
    "footway": "PATH", "path": "PATH", "cycleway": "PATH", "pedestrian": "PATH", "track": "PATH",
    "steps": "STEPS",
    "residential": "QUIET", "living_street": "QUIET", "unclassified": "QUIET", "service": "QUIET",
    "tertiary": "MEDIUM", "tertiary_link": "MEDIUM",
    "secondary": "MAIN", "secondary_link": "MAIN", "primary": "MAIN", "primary_link": "MAIN",
    "trunk": "MAIN", "trunk_link": "MAIN",
}
SKIPPED_SERVICE = {"parking_aisle", "driveway", "drive-through", "emergency_access"}

CROSSING_REACH_M = 45  # how far from a junction its crossings can be
CROSSING_GAP_M = 6  # a crossing drawn beside a street rather than over it
AT_JUNCTION_M = 2  # a crossing this close to a junction is at it
SAME_STREET_DEG = 45

LAT_M = 111_320.0
LON_M = LAT_M * math.cos(math.radians(36.03))


def xy(lat, lon):
    return lon * LON_M, lat * LAT_M


def walkable(tags):
    if tags.get("foot") in ("yes", "designated"):
        return tags["highway"] in KINDS
    return (
        tags["highway"] in KINDS
        and tags.get("foot") != "no"
        and tags.get("access") not in ("no", "private")
        and tags.get("motorroad") != "yes"
        and tags.get("service") not in SKIPPED_SERVICE
        and tags.get("area") != "yes"
    )


def read_crossings(path):
    """Where each crossing is, as two kerbs in metres, and whether it has a light."""
    crossings = []
    for line in path.read_text(encoding="utf-8").splitlines():
        if line and not line.startswith("#"):
            id_, lat_a, lon_a, lat_b, lon_b, signal, _ = line.split("\t")
            a, b = xy(float(lat_a), float(lon_a)), xy(float(lat_b), float(lon_b))
            crossings.append((id_ if signal != "NONE" else "n", a, b))
    return crossings


def split_at_junctions(ways):
    """Streets from one junction to the next. A change of kind along a way counts as a junction."""
    position, uses, kinds = {}, collections.Counter(), collections.defaultdict(set)
    for way in ways:
        kind = KINDS[way["tags"]["highway"]]
        for id_, p in zip(way["nodes"], way["geometry"]):
            position[id_] = (p["lat"], p["lon"])
            kinds[id_].add(kind)
        for a, b in zip(way["nodes"], way["nodes"][1:]):
            uses[a] += 1
            uses[b] += 1

    def is_junction(node):
        return uses[node] != 2 or len(kinds[node]) > 1

    pieces = []
    for way in ways:
        piece = [way["nodes"][0]]
        for node in way["nodes"][1:]:
            piece.append(node)
            if is_junction(node):
                pieces.append((KINDS[way["tags"]["highway"]], piece))
                piece = [node]
        if len(piece) > 1:
            pieces.append((KINDS[way["tags"]["highway"]], piece))
    return position, join(pieces, is_junction)


def join(pieces, is_junction):
    """A street may be cut into several OSM ways between two junctions."""
    ends = collections.defaultdict(list)
    for i, (_, nodes) in enumerate(pieces):
        ends[nodes[0]].append(i)
        ends[nodes[-1]].append(i)
    used, streets = set(), []
    for i, (kind, nodes) in enumerate(pieces):
        if i in used:
            continue
        used.add(i)
        nodes = list(nodes)
        for _ in range(2):  # extend the end, then the start
            while not is_junction(nodes[-1]) and nodes[0] != nodes[-1]:
                other = next((j for j in ends[nodes[-1]] if j not in used), None)
                if other is None:
                    break
                used.add(other)
                more = pieces[other][1]
                nodes += more[1:] if more[0] == nodes[-1] else more[-2::-1]
            nodes.reverse()
        # A loop needs a second junction: leaving and coming back would be the same end.
        if nodes[0] == nodes[-1]:
            if len(nodes) < 4:
                continue
            middle = len(nodes) // 2
            streets += [(kind, nodes[:middle + 1]), (kind, nodes[middle:])]
        else:
            streets.append((kind, nodes))
    return streets


def largest_network(streets):
    neighbours = collections.defaultdict(list)
    for _, nodes in streets:
        neighbours[nodes[0]].append(nodes[-1])
        neighbours[nodes[-1]].append(nodes[0])
    seen, best = set(), set()
    for start in neighbours:
        if start in seen:
            continue
        group, queue = {start}, [start]
        while queue:
            for node in neighbours[queue.pop()]:
                if node not in group:
                    group.add(node)
                    queue.append(node)
        seen |= group
        best = max(best, group, key=len)
    return [s for s in streets if s[1][0] in best]


def meeting_point(a, b, c, d):
    """How far along a-b the crossing c-d meets it, in metres, or None."""
    ab, cd = (b[0] - a[0], b[1] - a[1]), (d[0] - c[0], d[1] - c[1])
    length = math.hypot(*ab)
    if length == 0:
        return None
    reach = CROSSING_GAP_M / max(math.hypot(*cd), 1.0)
    cross = ab[0] * cd[1] - ab[1] * cd[0]
    if abs(cross) < 0.5 * length * math.hypot(*cd):  # under 30 degrees: it runs along the street
        return None
    ac = (c[0] - a[0], c[1] - a[1])
    along = (ac[0] * cd[1] - ac[1] * cd[0]) / cross
    across = (ac[0] * ab[1] - ac[1] * ab[0]) / cross
    slack = 1.0 / length
    if -slack <= along <= 1 + slack and -reach <= across <= 1 + reach:
        return max(0.0, along * length)
    return None


def bearing(a, b):
    return math.degrees(math.atan2(b[0] - a[0], b[1] - a[1]))


class CrossingFinder:
    """Finds how to cross a street near one of its ends."""

    def __init__(self, streets, points, crossings):
        self.points = points
        self.streets = streets
        self.at = collections.defaultdict(list)
        for i, (_, nodes) in enumerate(streets):
            self.at[nodes[0]].append(i)
            self.at[nodes[-1]].append(i)
        self.grid = collections.defaultdict(list)
        for crossing in crossings:
            _, a, b = crossing
            self.grid[self.cell(((a[0] + b[0]) / 2, (a[1] + b[1]) / 2))].append(crossing)

    @staticmethod
    def cell(p):
        return int(p[0] // 100), int(p[1] // 100)

    def near(self, p):
        x, y = self.cell(p)
        return [c for i in (-1, 0, 1) for j in (-1, 0, 1) for c in self.grid.get((x + i, y + j), ())]

    def find(self, street, node):
        kind = self.streets[street][0]
        if kind in ("PATH", "STEPS"):
            return "-"
        start = self.points[node]
        candidates = self.near(start)
        walked = 0.0
        seen = {street}
        while candidates:
            nodes = self.streets[street][1]
            line = [self.points[n] for n in (nodes if nodes[0] == node else nodes[::-1])]
            for i, (a, b) in enumerate(zip(line, line[1:])):
                met = [(m, id_) for id_, c, d in candidates if (m := meeting_point(a, b, c, d)) is not None]
                # At the same spot, a light says more than a crossing without one.
                met = [m for m in met if walked + m[0] <= CROSSING_REACH_M]
                if met:
                    along, id_ = min(met, key=lambda m: (round(m[0]), m[1] == "n"))
                    # Set back at the next junction, where the crossing is mapped as a way of its own: the street is
                    # crossed there, so not in the middle of this junction. A quiet street without a light still is.
                    set_back = walked + along > AT_JUNCTION_M and i == len(line) - 2 and \
                        math.dist(a, b) - along <= AT_JUNCTION_M
                    if set_back:
                        return "-" if kind == "QUIET" and id_ == "n" else "x"
                    return id_
                walked += math.dist(a, b)
                if walked > CROSSING_REACH_M:
                    break
            if walked > CROSSING_REACH_M:
                break
            # The street goes on after a small junction, such as a car park's.
            node = nodes[-1] if nodes[0] == node else nodes[0]
            heading = bearing(line[-2], line[-1])
            onward = None
            for other in self.at[node]:
                other_kind, other_nodes = self.streets[other]
                if other in seen or other_kind != kind:
                    continue
                step = other_nodes[1] if other_nodes[0] == node else other_nodes[-2]
                turn = abs((bearing(line[-1], self.points[step]) - heading + 180) % 360 - 180)
                if turn <= SAME_STREET_DEG and (onward is None or turn < onward[0]):
                    onward = (turn, other)
            if onward is None:
                break
            street = onward[1]
            seen.add(street)
        return "x" if kind == "MAIN" else "-"


def build(elements, crossings):
    ways = [w for w in elements if w["type"] == "way" and len(w["nodes"]) > 1 and walkable(w["tags"])]
    position, streets = split_at_junctions(ways)
    streets = largest_network(streets)
    points = {id_: xy(*p) for id_, p in position.items()}
    finder = CrossingFinder(streets, points, crossings)

    number, rows = {}, []
    for _, nodes in streets:
        for node in (nodes[0], nodes[-1]):
            if node not in number:
                number[node] = len(number)
                rows.append("N\t{:.5f}\t{:.5f}".format(*position[node]))
    for i, (kind, nodes) in enumerate(streets):
        steps, last = [], [round(v * 1e5) for v in position[nodes[0]]]
        for node in nodes[1:-1]:
            here = [round(v * 1e5) for v in position[node]]
            if here != last:
                steps.append(f"{here[0] - last[0]},{here[1] - last[1]}")
                last = here
        ends = finder.find(i, nodes[0]), finder.find(i, nodes[-1])
        rows.append("\t".join(["E", str(number[nodes[0]]), str(number[nodes[-1]]), kind, *ends, " ".join(steps)]))
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--input", type=pathlib.Path, help="use a saved Overpass response")
    parser.add_argument("--output", type=pathlib.Path, default=ASSETS / "pohang_streets.tsv")
    args = parser.parse_args()

    if args.input:
        data = json.loads(args.input.read_text(encoding="utf-8"))
    else:
        request = urllib.request.Request(
            ENDPOINT,
            data=urllib.parse.urlencode({"data": QUERY}).encode(),
            headers={"User-Agent": "street-dataset-builder/1.0"},
        )
        with urllib.request.urlopen(request, timeout=200) as response:
            data = json.load(response)
    if data.get("remark"):  # Overpass reports timeouts here, with HTTP 200 and partial data
        raise SystemExit(f"Overpass: {data['remark']}")

    rows = build(data["elements"], read_crossings(ASSETS / "pohang_crossings.tsv"))
    if not rows:
        raise SystemExit("No streets returned; leaving the existing file untouched.")
    header = [
        "# © OpenStreetMap contributors, ODbL 1.0. Generated by tools/fetch_streets.py",
        f"# OSM data as of {data['osm3s']['timestamp_osm_base']}",
    ]
    args.output.write_text("\n".join(header + rows) + "\n", encoding="utf-8", newline="\n")
    print(f"{sum(r[0] == 'N' for r in rows)} junctions, {sum(r[0] == 'E' for r in rows)} streets -> {args.output}")


if __name__ == "__main__":
    main()
