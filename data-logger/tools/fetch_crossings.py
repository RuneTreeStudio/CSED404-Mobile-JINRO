#!/usr/bin/env python3
"""Build app/src/main/assets/pohang_crossings.tsv from OpenStreetMap (ODbL).

Usage: python3 tools/fetch_crossings.py [--input saved_overpass.json] [--output file.tsv]

Columns: id, latA, lonA, latB, lonB, signal, geometry
  A and B are the two kerb ends.
  signal:   TAGGED  OSM says the crossing has signals
            NEAR    not tagged, but a traffic signal is within 35 m (an estimate)
            NONE    neither
  geometry: MAPPED  drawn as a line in OSM
            DERIVED only a point in OSM; drawn perpendicular to its road
"""
import argparse
import json
import math
import pathlib
import urllib.parse
import urllib.request

BBOX = "35.95,129.30,36.12,129.45"
ENDPOINT = "https://overpass-api.de/api/interpreter"
QUERY = f"""[out:json][timeout:120];
node["highway"="crossing"]({BBOX})->.c;
way(bn.c)["highway"]->.roads;
(.c; way["footway"="crossing"]({BBOX}); node["highway"="traffic_signals"]({BBOX}); .roads;);
out body geom;"""

SIGNAL_RADIUS_M = 35
DUPLICATE_RADIUS_M = 8
NOT_ROADS = {"footway", "path", "cycleway", "steps", "pedestrian", "corridor", "track"}
LANES_BY_CLASS = {"trunk": 6, "primary": 6, "secondary": 4, "tertiary": 2}
LANE_WIDTH_M = 3.25

LAT_M = 111_320.0
LON_M = LAT_M * math.cos(math.radians(36.03))


def xy(point):
    return point["lon"] * LON_M, point["lat"] * LAT_M


def lat_lon(p):
    return p[1] / LAT_M, p[0] / LON_M


def distance_to_segment(p, a, b):
    dx, dy = b[0] - a[0], b[1] - a[1]
    length_sq = dx * dx + dy * dy
    t = 0.0 if length_sq == 0 else ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / length_sq
    t = max(0.0, min(1.0, t))
    return math.dist(p, (a[0] + t * dx, a[1] + t * dy))


def road_width(tags):
    try:
        return float(tags["width"].split()[0])
    except (KeyError, ValueError, IndexError):
        pass
    try:
        lanes = int(tags["lanes"])
    except (KeyError, ValueError):
        lanes = LANES_BY_CLASS.get(tags["highway"].removesuffix("_link"), 2)
        if tags.get("oneway") == "yes":
            lanes = max(1, lanes // 2)
    return max(6.0, lanes * LANE_WIDTH_M)


def derive_ends(node, roads):
    """Kerb ends of a point-only crossing, or None if it is not on a road."""
    road = next((r for r in roads if node["id"] in r["nodes"]), None)
    if road is None:
        return None
    i = road["nodes"].index(node["id"])
    geometry = road["geometry"]
    before, after = xy(geometry[max(0, i - 1)]), xy(geometry[min(len(geometry) - 1, i + 1)])
    dx, dy = after[0] - before[0], after[1] - before[1]
    length = math.hypot(dx, dy)
    if length == 0:
        return None
    half = road_width(road["tags"]) / 2
    nx, ny = -dy / length * half, dx / length * half
    x, y = xy(node)
    return (x - nx, y - ny), (x + nx, y + ny)


def build(elements):
    nodes = [e for e in elements if e["type"] == "node"]
    ways = [e for e in elements if e["type"] == "way"]
    signals = [xy(n) for n in nodes if n["tags"].get("highway") == "traffic_signals"]
    roads = [w for w in ways if w["tags"].get("highway") not in NOT_ROADS | {None}]

    crossings = []
    for way in ways:
        if way["tags"].get("footway") != "crossing":
            continue
        a, b = xy(way["geometry"][0]), xy(way["geometry"][-1])
        if math.dist(a, b) >= 2:  # drops closed loops and slivers, which have no bearing
            crossings.append((f"osm:way/{way['id']}", a, b, way["tags"], "MAPPED"))

    mapped = list(crossings)
    for node in nodes:
        if node["tags"].get("highway") != "crossing":
            continue
        if any(distance_to_segment(xy(node), a, b) <= DUPLICATE_RADIUS_M for _, a, b, _, _ in mapped):
            continue
        ends = derive_ends(node, roads)
        if ends:
            crossings.append((f"osm:node/{node['id']}", *ends, node["tags"], "DERIVED"))

    rows = []
    for id_, a, b, tags, geometry in sorted(crossings, key=lambda c: c[0]):
        if "traffic_signals" in tags.get("crossing", "") or tags.get("crossing:signals") == "yes":
            signal = "TAGGED"
        elif any(distance_to_segment(s, a, b) < SIGNAL_RADIUS_M for s in signals):
            signal = "NEAR"
        else:
            signal = "NONE"
        coords = [f"{v:.7f}" for v in (*lat_lon(a), *lat_lon(b))]
        rows.append("\t".join([id_, *coords, signal, geometry]))
    return rows


def main():
    default_output = pathlib.Path(__file__).parent.parent / "app/src/main/assets/pohang_crossings.tsv"
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--input", type=pathlib.Path, help="use a saved Overpass response")
    parser.add_argument("--output", type=pathlib.Path, default=default_output)
    args = parser.parse_args()

    if args.input:
        data = json.loads(args.input.read_text(encoding="utf-8"))
    else:
        request = urllib.request.Request(
            ENDPOINT,
            data=urllib.parse.urlencode({"data": QUERY}).encode(),
            headers={"User-Agent": "crossing-dataset-builder/1.0"},
        )
        with urllib.request.urlopen(request, timeout=180) as response:
            data = json.load(response)
    if data.get("remark"):  # Overpass reports timeouts here, with HTTP 200 and partial data
        raise SystemExit(f"Overpass: {data['remark']}")

    rows = build(data["elements"])
    if not rows:
        raise SystemExit("No crossings returned; leaving the existing file untouched.")
    header = [
        "# © OpenStreetMap contributors, ODbL 1.0. Generated by tools/fetch_crossings.py",
        f"# OSM data as of {data['osm3s']['timestamp_osm_base']}",
        "# id\tlatA\tlonA\tlatB\tlonB\tsignal\tgeometry",
    ]
    args.output.write_text("\n".join(header + rows) + "\n", encoding="utf-8", newline="\n")
    print(f"{len(rows)} crossings -> {args.output}")


if __name__ == "__main__":
    main()
