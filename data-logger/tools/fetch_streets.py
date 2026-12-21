#!/usr/bin/env python3
"""Build app/src/main/assets/pohang_streets.tsv from OpenStreetMap (ODbL), for planning running routes.

Usage: python3 tools/fetch_streets.py [--input saved_overpass.json] [--output file.tsv]
Run tools/fetch_crossings.py first: the lights come from pohang_crossings.tsv, so that their ids match.

Two kinds of rows:
  N  lat  lon                                               a junction, numbered from 0 in the order of the file
  E  from  to  kind  crossingFrom  crossingTo  offset  median  line  a street between two junctions
    kind:      PATH, STEPS, QUIET, MEDIUM or MAIN
    crossing…: how one crosses this street on foot at that end
               -     freely
               x     not at all: a large road without any crossing there, or a crossing set back at another junction
               n     at a crossing without a light
               id    at this light, as in pohang_crossings.tsv
    offset:    how far from the line one walks on either side, in metres: on the pavement of a road, at the edge
               of a street without one, on the line itself for a path. Only used to draw routes.
    median:    -     a pavement on both sides
               L5.4  one line of a road drawn twice, the other line on its left (R: right), looking from its first
                     junction: no pavement on that side, and the middle of the road 5.4 m away
    line:      the points in between, as "dLat,dLon" steps in 1e-5 degrees from the first junction
"""
import argparse
import collections
import json
import math
import pathlib
import re
import statistics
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

# Where one walks beside a street, to draw routes on the pavement rather than in the middle of the road.
LANE_M = 3.0
# From the kerb to the pavement, on roads that have one. Where OSM draws both a sidewalk and a crossing over the road
# (December 2026), the sidewalk was 2.2 m beyond the kerb on main roads and 1.8 m on medium ones, as a median.
PAVEMENT_M = 2.0
HALF_WIDTHS_M = (1.5, 20.0)  # measured outside this range, a crossing is drawn oddly
SIDEWALK_M = 25.0  # a sidewalk further than this from the line of its road is not beside it
SIDEWALK_DEG = 15  # nor one that turns away from it more than this
MAX_OFFSET_M = 20.0
# A road drawn as two one-way lines, one for each direction: between them, there is no pavement.
MEDIAN_GAP_M = (2.0, 30.0)  # between the two lines (7 to 17 m in Pohang)
MEDIAN_DEG = 20  # how far from parallel
MEDIAN_SHARE = 0.5  # of the length of a street, beside the other line
MEDIAN_STEP_M = 10.0  # a street is compared with the others every so many metres
CLASS = {"MAIN": "road", "MEDIUM": "road", "QUIET": "street", "PATH": "path", "STEPS": "path"}
MIN_MEASURES = 5  # for the roads of a kind to have a typical width
# Crossings are drawn over the wider of the small streets only, so these keep their typical width: most are alleys.
TYPICAL_FROM_CROSSINGS = ("MAIN", "MEDIUM")
HALF_WIDTH_M = {  # by kind and one way, until the crossings of the city measure it
    ("MAIN", False): 7.5, ("MAIN", True): 5.0,
    ("MEDIUM", False): 5.0, ("MEDIUM", True): 3.5,
    ("QUIET", False): 3.0, ("QUIET", True): 2.5,
}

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


def one_way(tags):
    return tags.get("oneway") in ("yes", "1", "-1", "true")


def lanes(tags):
    number = re.match(r"\d+", tags.get("lanes", ""))
    return int(number.group()) if number and int(number.group()) > 0 else None


def half_widths(ways, crossings, report):
    """How far each road reaches on either side of its line, in metres, by way id.

    Measured where a crossing is drawn over it, from the kerb nearer to the line: on a road drawn as two one-way lines,
    that is the outer kerb of each. Otherwise from its lanes, otherwise what was measured on the roads of its kind.
    """
    grid = collections.defaultdict(list)
    for crossing in crossings:
        _, c, d = crossing
        grid[CrossingFinder.cell(((c[0] + d[0]) / 2, (c[1] + d[1]) / 2))].append(crossing)

    def near(a, b):
        (x1, y1), (x2, y2) = CrossingFinder.cell(a), CrossingFinder.cell(b)
        return [c for x in range(min(x1, x2) - 1, max(x1, x2) + 2) for y in range(min(y1, y2) - 1, max(y1, y2) + 2)
                for c in grid.get((x, y), ())]

    roads = [w for w in ways if KINDS[w["tags"]["highway"]] not in ("PATH", "STEPS")]
    measured, by_class = {}, collections.defaultdict(list)
    for way in roads:
        line = [xy(p["lat"], p["lon"]) for p in way["geometry"]]
        found = []
        for a, b in zip(line, line[1:]):
            for _, c, d in near(a, b):
                met = meeting(a, b, c, d, reach=0)
                if met and 0 < met[1] < 1:
                    kerb = min(met[1], 1 - met[1]) * math.dist(c, d)
                    if HALF_WIDTHS_M[0] <= kerb <= HALF_WIDTHS_M[1]:
                        found.append(kerb)
        if found:
            measured[way["id"]] = statistics.median(found)
            by_class[KINDS[way["tags"]["highway"]], one_way(way["tags"])].append(measured[way["id"]])

    typical = {
        key: statistics.median(by_class[key])
        if key[0] in TYPICAL_FROM_CROSSINGS and len(by_class[key]) >= MIN_MEASURES else value
        for key, value in HALF_WIDTH_M.items()
    }
    widths, sources = {}, collections.Counter()
    for way in roads:
        tags = way["tags"]
        if way["id"] in measured:
            widths[way["id"]], source = measured[way["id"]], "crossings"
        elif lanes(tags):
            widths[way["id"]], source = lanes(tags) * LANE_M / 2, "lanes"
        else:
            widths[way["id"]], source = typical[KINDS[tags["highway"]], one_way(tags)], "typical"
        sources[source] += 1
    report.append("half-widths from " + ", ".join(f"{source} {n}" for source, n in sources.most_common()))
    report.append("typical half-widths: " + ", ".join(
        f"{kind}{' one way' if one else ''} {width:.1f} m ({len(by_class[kind, one])} measured)"
        for (kind, one), width in typical.items()))
    return widths


def sidewalks_beside(ways):
    """How far the sidewalks drawn beside a road are from its line, in metres, by way id: each part of a sidewalk
    belongs to the road whose line is nearest, and roughly parallel to it."""
    roads, grid = [], collections.defaultdict(list)
    for way in ways:
        if KINDS[way["tags"]["highway"]] in ("PATH", "STEPS"):
            continue
        line = [xy(p["lat"], p["lon"]) for p in way["geometry"]]
        for a, b in zip(line, line[1:]):
            grid[int((a[0] + b[0]) / 2 // SIDEWALK_M), int((a[1] + b[1]) / 2 // SIDEWALK_M)].append(len(roads))
            roads.append((way["id"], a, b))

    found = collections.defaultdict(list)
    for way in ways:
        if way["tags"].get("footway") != "sidewalk":
            continue
        line = [xy(p["lat"], p["lon"]) for p in way["geometry"]]
        for a, b in zip(line, line[1:]):
            if math.dist(a, b) < 1:
                continue
            middle = ((a[0] + b[0]) / 2, (a[1] + b[1]) / 2)
            x, y = int(middle[0] // SIDEWALK_M), int(middle[1] // SIDEWALK_M)
            nearest = None
            for i in (-1, 0, 1):
                for j in (-1, 0, 1):
                    for road, c, d in (roads[k] for k in grid.get((x + i, y + j), ())):
                        turn = abs((bearing(a, b) - bearing(c, d)) % 180)
                        if min(turn, 180 - turn) > SIDEWALK_DEG:
                            continue
                        distance = distance_to_segment(middle, c, d)
                        if distance <= SIDEWALK_M and (nearest is None or distance < nearest[0]):
                            nearest = (distance, road)
            if nearest:
                found[nearest[1]] += [nearest[0]] * max(1, round(math.dist(a, b)))  # by length
    return {road: statistics.median(distances) for road, distances in found.items()}


def distance_to_segment(p, a, b):
    ab = (b[0] - a[0], b[1] - a[1])
    squared = ab[0] ** 2 + ab[1] ** 2
    t = 0.0 if squared == 0 else max(0.0, min(1.0, ((p[0] - a[0]) * ab[0] + (p[1] - a[1]) * ab[1]) / squared))
    return math.dist(p, (a[0] + t * ab[0], a[1] + t * ab[1]))


def walk_offsets(ways, crossings, report):
    """How far from the line of each street one walks, by way id: on the sidewalk drawn beside it if any, else on its
    pavement for a larger road, at its edge for a smaller one, on the line itself for a path."""
    widths = half_widths(ways, crossings, report)
    sidewalks = sidewalks_beside(ways)
    report.append(f"offsets from the sidewalks drawn beside {len(sidewalks)} roads")
    offsets = {}
    for way in ways:
        kind = KINDS[way["tags"]["highway"]]
        if kind in ("PATH", "STEPS"):
            offsets[way["id"]] = 0.0
        elif way["id"] in sidewalks:
            offsets[way["id"]] = min(MAX_OFFSET_M, sidewalks[way["id"]])
        else:
            margin = PAVEMENT_M if kind in ("MAIN", "MEDIUM") else 0.0
            offsets[way["id"]] = min(MAX_OFFSET_M, widths[way["id"]] + margin)
    return offsets


Street = collections.namedtuple("Street", "kind nodes offset one_way")


def medians(streets, points):
    """For each street that is one line of a road drawn twice: on which side the other line is, looking from its first
    junction ("L" or "R"), and how far the middle of the road is, by street index. The other line is one way too, of the
    same class, nearly parallel, and beside it along most of its length. A one-way service road beside a main road is
    not its other line: its pavement is between them."""
    lines = {i: [points[n] for n in street.nodes] for i, street in enumerate(streets)
             if street.one_way and street.kind not in ("PATH", "STEPS")}
    size = MEDIAN_GAP_M[1]
    grid = collections.defaultdict(list)
    for i, line in lines.items():
        for a, b in zip(line, line[1:]):
            for x in range(int(min(a[0], b[0]) // size) - 1, int(max(a[0], b[0]) // size) + 2):
                for y in range(int(min(a[1], b[1]) // size) - 1, int(max(a[1], b[1]) // size) + 2):
                    grid[x, y].append((i, a, b))

    found = {}
    for i, line in lines.items():
        total, beside = 0.0, {"L": [], "R": []}
        for a, b in zip(line, line[1:]):
            length = math.dist(a, b)
            if length == 0:
                continue
            steps = max(1, math.ceil(length / MEDIAN_STEP_M))
            for k in range(steps):
                t = (k + 0.5) / steps
                at = (a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1]))
                total += length / steps
                nearest = None
                for j, c, d in grid.get((int(at[0] // size), int(at[1] // size)), ()):
                    turn = abs((bearing(a, b) - bearing(c, d)) % 180)
                    if j == i or CLASS[streets[j].kind] != CLASS[streets[i].kind] or min(turn, 180 - turn) > MEDIAN_DEG:
                        continue
                    cd = (d[0] - c[0], d[1] - c[1])
                    squared = cd[0] ** 2 + cd[1] ** 2
                    along = ((at[0] - c[0]) * cd[0] + (at[1] - c[1]) * cd[1]) / squared if squared else -1
                    if not 0 <= along <= 1:
                        continue  # not beside it
                    foot = (c[0] + along * cd[0], c[1] + along * cd[1])
                    gap = math.dist(at, foot)
                    if MEDIAN_GAP_M[0] <= gap <= MEDIAN_GAP_M[1] and (nearest is None or gap < nearest[0]):
                        left = (b[0] - a[0]) * (foot[1] - a[1]) - (b[1] - a[1]) * (foot[0] - a[0]) > 0
                        nearest = (gap, "L" if left else "R")
                if nearest:
                    beside[nearest[1]].append((length / steps, nearest[0]))
        side = max(beside, key=lambda s: sum(part for part, _ in beside[s]))
        if total and sum(part for part, _ in beside[side]) >= MEDIAN_SHARE * total:
            found[i] = side, statistics.median(gap for _, gap in beside[side]) / 2
    return found


def split_at_junctions(ways, offsets):
    """Streets from one junction to the next, with their offset. A change of kind along a way counts as a junction."""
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
        kind, offset, single = KINDS[way["tags"]["highway"]], offsets[way["id"]], one_way(way["tags"])
        piece = [way["nodes"][0]]
        for node in way["nodes"][1:]:
            piece.append(node)
            if is_junction(node):
                pieces.append((kind, piece, offset, single))
                piece = [node]
        if len(piece) > 1:
            pieces.append((kind, piece, offset, single))

    def metres(nodes):
        return sum(math.dist(xy(*position[a]), xy(*position[b])) for a, b in zip(nodes, nodes[1:]))

    return position, join(pieces, is_junction, metres)


def join(pieces, is_junction, metres):
    """A street may be cut into several OSM ways between two junctions. Its offset is their mean, by length. It is one
    way if all of them are."""
    ends = collections.defaultdict(list)
    for i, (_, nodes, *_) in enumerate(pieces):
        ends[nodes[0]].append(i)
        ends[nodes[-1]].append(i)
    used, streets = set(), []
    for i, (kind, nodes, offset, single) in enumerate(pieces):
        if i in used:
            continue
        used.add(i)
        nodes = list(nodes)
        length = metres(nodes)
        total, weighted = length, offset * length
        for _ in range(2):  # extend the end, then the start
            while not is_junction(nodes[-1]) and nodes[0] != nodes[-1]:
                other = next((j for j in ends[nodes[-1]] if j not in used), None)
                if other is None:
                    break
                used.add(other)
                _, more, more_offset, more_single = pieces[other]
                single = single and more_single
                length = metres(more)
                total += length
                weighted += more_offset * length
                nodes += more[1:] if more[0] == nodes[-1] else more[-2::-1]
            nodes.reverse()
        offset = weighted / total if total > 0 else offset
        # A loop needs a second junction: leaving and coming back would be the same end.
        if nodes[0] == nodes[-1]:
            if len(nodes) < 4:
                continue
            middle = len(nodes) // 2
            streets += [Street(kind, nodes[:middle + 1], offset, single), Street(kind, nodes[middle:], offset, single)]
        else:
            streets.append(Street(kind, nodes, offset, single))
    return streets


def largest_network(streets):
    neighbours = collections.defaultdict(list)
    for _, nodes, *_ in streets:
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


def meeting(a, b, c, d, reach=CROSSING_GAP_M):
    """Where the crossing c-d meets the street a-b, or None: how far along a-b in metres, and which share of c-d is
    before it. The crossing may stop up to [reach] metres short of the street."""
    ab, cd = (b[0] - a[0], b[1] - a[1]), (d[0] - c[0], d[1] - c[1])
    length = math.hypot(*ab)
    if length == 0:
        return None
    reach = reach / max(math.hypot(*cd), 1.0)
    cross = ab[0] * cd[1] - ab[1] * cd[0]
    if abs(cross) < 0.5 * length * math.hypot(*cd):  # under 30 degrees: it runs along the street
        return None
    ac = (c[0] - a[0], c[1] - a[1])
    along = (ac[0] * cd[1] - ac[1] * cd[0]) / cross
    across = (ac[0] * ab[1] - ac[1] * ab[0]) / cross
    slack = 1.0 / length
    if -slack <= along <= 1 + slack and -reach <= across <= 1 + reach:
        return max(0.0, along * length), across
    return None


def meeting_point(a, b, c, d):
    """How far along a-b the crossing c-d meets it, in metres, or None."""
    met = meeting(a, b, c, d)
    return None if met is None else met[0]


def bearing(a, b):
    return math.degrees(math.atan2(b[0] - a[0], b[1] - a[1]))


class CrossingFinder:
    """Finds how to cross a street near one of its ends."""

    def __init__(self, streets, points, crossings):
        self.points = points
        self.streets = streets
        self.at = collections.defaultdict(list)
        for i, (_, nodes, *_) in enumerate(streets):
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
                other_kind, other_nodes, *_ = self.streets[other]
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


def build(elements, crossings, report=None):
    """The rows of the file. What [report] receives says where the offsets come from."""
    ways = [w for w in elements if w["type"] == "way" and len(w["nodes"]) > 1 and walkable(w["tags"])]
    offsets = walk_offsets(ways, crossings, [] if report is None else report)
    position, streets = split_at_junctions(ways, offsets)
    streets = largest_network(streets)
    points = {id_: xy(*p) for id_, p in position.items()}
    finder = CrossingFinder(streets, points, crossings)
    middles = medians(streets, points)
    if report is not None:
        report.append(f"{len(middles)} streets are one line of a road drawn twice: no pavement on the side of the other")

    number, rows = {}, []
    for _, nodes, *_ in streets:
        for node in (nodes[0], nodes[-1]):
            if node not in number:
                number[node] = len(number)
                rows.append("N\t{:.5f}\t{:.5f}".format(*position[node]))
    for i, (kind, nodes, offset, _) in enumerate(streets):
        steps, last = [], [round(v * 1e5) for v in position[nodes[0]]]
        for node in nodes[1:-1]:
            here = [round(v * 1e5) for v in position[node]]
            if here != last:
                steps.append(f"{here[0] - last[0]},{here[1] - last[1]}")
                last = here
        ends = finder.find(i, nodes[0]), finder.find(i, nodes[-1])
        median = "{}{:.1f}".format(*middles[i]) if i in middles else "-"
        rows.append("\t".join(
            ["E", str(number[nodes[0]]), str(number[nodes[-1]]), kind, *ends, f"{offset:.1f}", median, " ".join(steps)]
        ))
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

    report = []
    rows = build(data["elements"], read_crossings(ASSETS / "pohang_crossings.tsv"), report)
    if not rows:
        raise SystemExit("No streets returned; leaving the existing file untouched.")
    header = [
        "# © OpenStreetMap contributors, ODbL 1.0. Generated by tools/fetch_streets.py",
        f"# OSM data as of {data['osm3s']['timestamp_osm_base']}",
    ]
    args.output.write_text("\n".join(header + rows) + "\n", encoding="utf-8", newline="\n")
    print(f"{sum(r[0] == 'N' for r in rows)} junctions, {sum(r[0] == 'E' for r in rows)} streets -> {args.output}")
    print("\n".join(report))


if __name__ == "__main__":
    main()
