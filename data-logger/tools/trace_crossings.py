#!/usr/bin/env python3
"""Add the crossings that OpenStreetMap lacks, traced once from Esri World Imagery, to tools/imagery_crossings.tsv.

This was a one-time job: the crossings it found are in that file, which fetch_crossings.py merges. It is kept to show
how they were found, and to do it again. Needs Pillow and numpy. Everything bulky goes in a work folder outside the
repo (--work): the tiles, the images to look at, the readings and the Overpass responses.

  overpass/crossings.json  the response to fetch_crossings.QUERY
  overpass/streets.json    the response to fetch_streets.QUERY

Steps, each a subcommand:
  places    one image per place with traffic lights but no crossing within 35 m, to read by eye
  calib     the same for junctions OSM has mapped, with their crossings hidden; with --score, how far off the
            readings were
  build     readings (and accepted candidates) -> crossings across their road, written to --output
  check     the built crossings drawn on the imagery, to look at again

Readings are JSON: {"P001": [[x, y], [x1, y1, x2, y2], ...], ...} in the pixels of that place's image. A point is the
middle of a crossing, drawn across the nearest road; four numbers are its two ends, for one that is not.

Tiles are zoom 19, about 0.24 m per pixel in Pohang. Where Esri has none ("Map data not yet available"), the place is
skipped: zoom 18 is too coarse for the stripes.
"""
import argparse
import collections
import io
import json
import math
import pathlib
import sys
import time
import urllib.error
import urllib.request
import uuid

import numpy as np
from PIL import Image, ImageDraw

sys.path.insert(0, str(pathlib.Path(__file__).parent))
import fetch_crossings  # noqa: E402
from fetch_crossings import LAT_M, LON_M, distance_to_segment, road_width  # noqa: E402

ZOOM = 19
WORLD_PX = 256 * 2 ** ZOOM
TILE_URL = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
USER_AGENT = "crossing-dataset-builder/1.0 (one-time tracing of crosswalks)"
REQUEST_GAP_S = 0.4

CAR_ROADS = {
    "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "living_street", "service",
    "trunk_link", "primary_link", "secondary_link", "tertiary_link",
}
SKIPPED_SERVICE = {"parking_aisle", "driveway", "drive-through", "emergency_access"}

PLACE_RADIUS_M = 80  # traffic lights this close are one place
VIEW_PX = 768
MIN_COVERAGE = 0.75  # share of a view that must have imagery
SNAP_M = 12  # a crossing further than this from any car road is dropped
SAME_M = 8  # two traced crossings this close are one
UUID_SPACE = uuid.UUID("6f1c5a52-3f0e-4c1e-9a8e-1d2b7c9e4a10")


def metres(lat, lon):
    return lon * LON_M, lat * LAT_M


def world_px(lat, lon):
    return (lon + 180) / 360 * WORLD_PX, (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * WORLD_PX


def world_lat_lon(x, y):
    return math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * y / WORLD_PX)))), x / WORLD_PX * 360 - 180


def metres_per_px(lat):
    return 156543.03392 * math.cos(math.radians(lat)) / 2 ** ZOOM


class Tiles:
    """Esri tiles, fetched slowly and kept in a cache. None where Esri has no imagery."""

    def __init__(self, cache):
        self.cache = cache
        self.cache.mkdir(parents=True, exist_ok=True)
        self.last_request = 0.0
        self.fetched = 0

    def raw(self, x, y):
        f = self.cache / f"{x}_{y}.jpg"
        if not f.exists():
            request = urllib.request.Request(TILE_URL.format(z=ZOOM, x=x, y=y), headers={"User-Agent": USER_AGENT})
            for attempt in range(6):
                time.sleep(max(0.0, self.last_request + REQUEST_GAP_S - time.time()))
                self.last_request = time.time()
                try:
                    with urllib.request.urlopen(request, timeout=30) as response:
                        data = response.read()
                    break
                except urllib.error.HTTPError as e:  # a refusal: stop rather than insist
                    raise SystemExit(f"Tile {x},{y}: HTTP {e.code}. Stopping.")
                except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
                    if attempt == 5:
                        raise SystemExit(f"Tile {x},{y}: {e}. Stopping after 6 attempts.")
                    time.sleep(10 * 2 ** attempt)
            f.write_bytes(data)
            self.fetched += 1
        return f.read_bytes()

    def get(self, x, y):
        data = self.raw(x, y)
        image = Image.open(io.BytesIO(data)).convert("RGB")
        if len(data) < 4000 and np.asarray(image, dtype=float).std(axis=(0, 1)).max() < 40:
            return None  # the grey "Map data not yet available"
        return image


class View:
    """A square of imagery centred on a point, with conversions between its pixels and lat/lon."""

    def __init__(self, tiles, lat, lon, size=VIEW_PX):
        gx, gy = world_px(lat, lon)
        self.x0, self.y0, self.size = round(gx - size / 2), round(gy - size / 2), size
        self.image = Image.new("RGB", (size, size), (110, 110, 110))
        missing = total = 0
        for tx in range(self.x0 // 256, (self.x0 + size - 1) // 256 + 1):
            for ty in range(self.y0 // 256, (self.y0 + size - 1) // 256 + 1):
                total += 1
                tile = tiles.get(tx, ty)
                if tile is None:
                    missing += 1
                else:
                    self.image.paste(tile, (tx * 256 - self.x0, ty * 256 - self.y0))
        self.coverage = 1 - missing / total
        self.m_per_px = metres_per_px(lat)

    def px(self, lat, lon):
        x, y = world_px(lat, lon)
        return x - self.x0, y - self.y0

    def lat_lon(self, x, y):
        return world_lat_lon(self.x0 + x, self.y0 + y)


def annotate(view, signals=(), crossings=(), traced=()):
    """A grid with its coordinates, traffic lights in red, OSM crossings in cyan and traced ones numbered in magenta."""
    image = view.image.copy()
    overlay = Image.new("RGBA", image.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(overlay)
    for g in range(0, view.size, 64):
        d.line((g, 0, g, view.size), fill=(255, 255, 255, 70))
        d.line((0, g, view.size, g), fill=(255, 255, 255, 70))
    image = Image.alpha_composite(image.convert("RGBA"), overlay).convert("RGB")
    d = ImageDraw.Draw(image)
    for g in range(0, view.size, 64):
        for x, y in ((g + 2, 1), (1, g + 1)):
            d.text((x + 1, y + 1), str(g), fill=(0, 0, 0))
            d.text((x, y), str(g), fill=(255, 255, 0))
    for lat, lon in signals:
        x, y = view.px(lat, lon)
        d.ellipse((x - 6, y - 6, x + 6, y + 6), outline=(255, 40, 40), width=2)
    for (lat_a, lon_a), (lat_b, lon_b) in crossings:
        d.line((*view.px(lat_a, lon_a), *view.px(lat_b, lon_b)), fill=(0, 255, 255), width=2)
    for number, ((lat_a, lon_a), (lat_b, lon_b)) in traced:
        a, b = view.px(lat_a, lon_a), view.px(lat_b, lon_b)
        d.line((*a, *b), fill=(255, 0, 255), width=2)
        d.text((b[0] + 3, b[1] + 3), str(number), fill=(255, 0, 255))
    ten_m = 10 / view.m_per_px
    d.line((8, view.size - 10, 8 + ten_m, view.size - 10), fill=(255, 255, 255), width=3)
    d.text((12 + ten_m, view.size - 16), "10 m", fill=(255, 255, 255))
    return image


class Osm:
    """What the saved Overpass responses say: traffic lights, crossings as the app has them, and car roads."""

    def __init__(self, work):
        crossings = json.loads((work / "overpass/crossings.json").read_text(encoding="utf-8"))["elements"]
        streets = json.loads((work / "overpass/streets.json").read_text(encoding="utf-8"))["elements"]
        self.signals = [(n["lat"], n["lon"]) for n in crossings
                        if n["type"] == "node" and n.get("tags", {}).get("highway") == "traffic_signals"]
        self.crossings = []  # kerb ends, as fetch_crossings.py writes them for the app
        for row in fetch_crossings.build(crossings):
            f = row.split("\t")
            self.crossings.append(((float(f[1]), float(f[2])), (float(f[3]), float(f[4]))))
        self.crossings_m = [(metres(*a), metres(*b)) for a, b in self.crossings]
        # Any trace of a crossing, even one the app drops (a point off any road): it says something is there.
        self.crossing_points = [(n["lat"], n["lon"]) for n in crossings
                                if n["type"] == "node" and n.get("tags", {}).get("highway") == "crossing"]
        self.crossing_points += [(lat, lon) for ends in self.crossings for lat, lon in ends]
        self.roads = [w for w in streets if w["type"] == "way" and w["tags"].get("highway") in CAR_ROADS
                      and w["tags"].get("service") not in SKIPPED_SERVICE and w["tags"].get("area") != "yes"]
        self.road_segments = []  # (a, b) in metres, tags
        for w in self.roads:
            points = [metres(p["lat"], p["lon"]) for p in w["geometry"]]
            self.road_segments += [(a, b, w["tags"]) for a, b in zip(points, points[1:]) if a != b]
        self.segment_grid = collections.defaultdict(list)
        for i, (a, b, _) in enumerate(self.road_segments):
            for cell in cells_along(a, b):
                self.segment_grid[cell].append(i)

    def known_near(self, a, b):
        """Whether OSM has this crossing already (a and b in metres), by the rule fetch_crossings.py applies."""
        return fetch_crossings.near_crossing(a, b, self.crossings_m, fetch_crossings.TRACED_DUPLICATE_M)

    def nearest_road(self, p):
        """The car-road segment closest to p (metres), as (distance, a, b, tags), or None."""
        best = None
        x, y = int(p[0] // 50), int(p[1] // 50)
        for i in {i for dx in (-1, 0, 1) for dy in (-1, 0, 1) for i in self.segment_grid.get((x + dx, y + dy), ())}:
            a, b, tags = self.road_segments[i]
            d = distance_to_segment(p, a, b)
            if best is None or d < best[0]:
                best = (d, a, b, tags)
        return best


def cells_along(a, b):
    steps = max(1, int(math.dist(a, b) // 25))
    return {(int((a[0] + (b[0] - a[0]) * i / steps) // 50), int((a[1] + (b[1] - a[1]) * i / steps) // 50))
            for i in range(steps + 1)}


def bare_places(osm):
    """Traffic lights without any crossing within 35 m, grouped into places."""
    points = [metres(*p) for p in osm.crossing_points]
    grid = collections.defaultdict(list)
    for p in points:
        grid[(int(p[0] // 50), int(p[1] // 50))].append(p)

    def has_crossing(p):
        x, y = int(p[0] // 50), int(p[1] // 50)
        return any(math.dist(p, q) <= fetch_crossings.SIGNAL_RADIUS_M
                   for dx in (-1, 0, 1) for dy in (-1, 0, 1) for q in grid.get((x + dx, y + dy), ()))

    groups = []
    for lat, lon in sorted(osm.signals):
        p = metres(lat, lon)
        if has_crossing(p):
            continue
        group = next((g for g in groups if math.dist(metres(*g[0]), p) < PLACE_RADIUS_M), None)
        if group:
            group.append((lat, lon))
        else:
            groups.append([(lat, lon)])
    places = []
    for group in sorted(groups, key=lambda g: (-g[0][0], g[0][1])):  # north to south
        lat = sum(p[0] for p in group) / len(group)
        lon = sum(p[1] for p in group) / len(group)
        places.append({"id": f"P{len(places) + 1:03d}", "lat": lat, "lon": lon, "signals": group})
    return places


def in_view(view, pairs):
    def inside(lat, lon):
        x, y = view.px(lat, lon)
        return -20 <= x < view.size + 20 and -20 <= y < view.size + 20

    return [ends for ends in pairs if any(inside(lat, lon) for lat, lon in ends)]


def cmd_places(args):
    osm = Osm(args.work)
    tiles = Tiles(args.work / "tiles")
    out = args.work / "places"
    out.mkdir(exist_ok=True)
    places, skipped = [], []
    for place in bare_places(osm):
        view = View(tiles, place["lat"], place["lon"])
        place["coverage"] = round(view.coverage, 2)
        (places if view.coverage >= MIN_COVERAGE else skipped).append(place)
        if view.coverage >= MIN_COVERAGE:
            annotate(view, osm.signals, in_view(view, osm.crossings)).save(out / f"{place['id']}.png")
    (out / "places.json").write_text(json.dumps(places + skipped, indent=1), encoding="utf-8")
    print(f"{len(places)} places to read, {len(skipped)} without imagery; {tiles.fetched} tiles fetched")
    for place in skipped:
        print(f"  skipped {place['id']} {place['lat']:.5f},{place['lon']:.5f} (imagery {place['coverage']:.0%})")


def calibration_junctions(osm, count):
    """Junctions with traffic lights and at least four mapped crossings, spread over the city."""
    mapped = [(metres(*a), metres(*b)) for a, b in osm.crossings]
    chosen = []
    for lat, lon in sorted(osm.signals, key=lambda s: (round(s[0], 2), round(s[1], 2), s)):
        p = metres(lat, lon)
        if sum(1 for a, b in mapped if math.dist(p, ((a[0] + b[0]) / 2, (a[1] + b[1]) / 2)) < 45) < 4:
            continue
        if all(math.dist(p, metres(*c)) > 1500 for c in chosen):
            chosen.append((lat, lon))
    step = max(1, len(chosen) // count)
    return chosen[::step][:count]


def cmd_calib(args):
    osm = Osm(args.work)
    out = args.work / "calib"
    out.mkdir(exist_ok=True)
    if args.score:
        score(json.loads((out / "hidden.json").read_text()), json.loads(args.score.read_text()), out)
        return
    tiles = Tiles(args.work / "tiles")
    hidden = {}
    for i, (lat, lon) in enumerate(calibration_junctions(osm, args.count)):
        view = View(tiles, lat, lon)
        if view.coverage < MIN_COVERAGE:
            continue
        key = f"C{i + 1:02d}"
        annotate(view, osm.signals).save(out / f"{key}.png")
        hidden[key] = {"m_per_px": view.m_per_px, "crossings": [
            [*view.px(*a), *view.px(*b)] for a, b in in_view(view, osm.crossings)]}
    (out / "hidden.json").write_text(json.dumps(hidden, indent=1))
    print(f"{len(hidden)} calibration images in {out}")


def score(hidden, readings, out):
    errors, invented, found, total = [], 0, 0, 0
    for key, truth in hidden.items():
        lines = [((c[0] + c[2]) / 2, (c[1] + c[3]) / 2, c) for c in truth["crossings"]]
        total += len(lines)
        matched = set()
        for reading in readings.get(key, []):
            middle = (reading[0], reading[1]) if len(reading) == 2 else (
                (reading[0] + reading[2]) / 2, (reading[1] + reading[3]) / 2)
            best = min(range(len(lines)), key=lambda i: distance_to_segment(middle, lines[i][2][:2], lines[i][2][2:]),
                       default=None)
            if best is None:
                invented += 1
                continue
            off = distance_to_segment(middle, lines[best][2][:2], lines[best][2][2:]) * truth["m_per_px"]
            if off > 8:
                invented += 1
                print(f"  {key}: reading {reading} is {off:.1f} m from any OSM crossing")
            else:
                errors.append(off)
                matched.add(best)
        found += len(matched)
    errors.sort()
    median = errors[len(errors) // 2] if errors else float("nan")
    print(f"found {found} of {total} OSM crossings; {invented} readings away from any; "
          f"distance to the OSM line: median {median:.1f} m, worst {max(errors, default=0):.1f} m")


def across(osm, middle, half=None):
    """A crossing through [middle] (metres), at right angles to the nearest car road, or None if no road is near."""
    road = osm.nearest_road(middle)
    if road is None or road[0] > SNAP_M:
        return None
    _, a, b, tags = road
    length = math.dist(a, b)
    ux, uy = (b[0] - a[0]) / length, (b[1] - a[1]) / length
    t = (middle[0] - a[0]) * ux + (middle[1] - a[1]) * uy
    on_road = (a[0] + ux * t, a[1] + uy * t)
    half = half or road_width(tags) / 2
    return (on_road[0] + uy * half, on_road[1] - ux * half), (on_road[0] - uy * half, on_road[1] + ux * half)


def to_lat_lon(p):
    return p[1] / LAT_M, p[0] / LON_M


REACH_PX = 110  # how far along the crossing its stripes are looked for: about 26 m
NUDGE_PX = (-12, -6, 0, 6, 12)  # a point read by eye may be off the middle of the bars by up to 3 m
MIN_REPEAT, MIN_STRENGTH = 0.4, 0.05  # lower than the sweep's: these stripes were seen by eye already


def bilinear(image, x, y):
    x0 = np.clip(np.floor(x).astype(int), 0, image.shape[1] - 2)
    y0 = np.clip(np.floor(y).astype(int), 0, image.shape[0] - 2)
    dx, dy = np.clip(x - x0, 0, 1), np.clip(y - y0, 0, 1)
    return (image[y0, x0] * (1 - dx) * (1 - dy) + image[y0, x0 + 1] * dx * (1 - dy)
            + image[y0 + 1, x0] * (1 - dx) * dy + image[y0 + 1, x0 + 1] * dx * dy)


def measure(tiles, lat, lon):
    """The two ends (lat, lon) of the zebra seen around a point, read from the imagery, or None.

    Only along the crossing does brightness repeat every 0.85-1.25 m (its bars run along the road), so every direction
    is tried, and the crossing goes as far as that repetition lasts. Taking the direction from the road instead fails
    near junctions, where the closest road is often a side street."""
    view = View(tiles, lat, lon, size=2 * (REACH_PX + 20))
    g = np.asarray(view.image.convert("L"), dtype=np.float32)
    c = view.size / 2
    t = np.arange(-REACH_PX, REACH_PX + 1)
    s = np.arange(-6, 7)  # 3 m along the bars
    middle = REACH_PX - WINDOW_PX // 2  # the window centred on the point
    best = None
    for degrees in np.arange(0, 180, 2):
        along = (math.cos(math.radians(degrees)), math.sin(math.radians(degrees)))  # pixels: x right, y down
        bars = (-along[1], along[0])
        for nudge in NUDGE_PX:
            ox, oy = c + nudge * bars[0], c + nudge * bars[1]
            profile = bilinear(g, ox + t[:, None] * along[0] + (s[None, :]) * bars[0],
                               oy + t[:, None] * along[1] + (s[None, :]) * bars[1]).mean(axis=1)
            repeat, strength = stripe_scores(profile[None, :])
            score = float((repeat[0] * strength[0])[middle - 10:middle + 11].max())
            if best is None or score > best[0]:
                best = (score, along, (ox, oy), repeat[0], strength[0])
    _, along, (ox, oy), repeat, strength = best
    good = np.flatnonzero((repeat >= MIN_REPEAT) & (strength >= MIN_STRENGTH))
    if len(good) == 0:
        return None
    # Runs of good windows; window k covers profile[k:k + WINDOW_PX], and the point is at REACH_PX.
    runs = np.split(good, np.flatnonzero(np.diff(good) > 3) + 1)
    run = next((r for r in runs if r[0] - 10 <= middle <= r[-1] + 10), None)
    if run is None:
        return None
    first = run[0] + WINDOW_PX / 4 - REACH_PX
    last = run[-1] + WINDOW_PX * 3 / 4 - REACH_PX
    if not 3 <= (last - first) * view.m_per_px <= 45:
        return None
    return tuple(view.lat_lon(ox + v * along[0], oy + v * along[1]) for v in (first, last))


def place_readings(args):
    """My readings of the place images, as (ends or a middle in metres, where it was found)."""
    if not args.readings:
        return []
    places = {p["id"]: p for p in json.loads((args.work / "places/places.json").read_text(encoding="utf-8"))}
    found = []
    for key, items in json.loads(args.readings.read_text()).items():
        gx, gy = world_px(places[key]["lat"], places[key]["lon"])
        x0, y0 = round(gx - VIEW_PX / 2), round(gy - VIEW_PX / 2)
        for item in items:
            points = [metres(*world_lat_lon(x0 + item[i], y0 + item[i + 1])) for i in range(0, len(item), 2)]
            found.append((points, None, key))
    return found


def reviewed_candidates(args):
    """The candidates of the sweep that I accepted on the contact sheets."""
    if not args.review:
        return []
    sheets = json.loads((args.work / "sheets/index.json").read_text())
    candidates = json.loads(args.candidates.read_text())
    found = []
    for sheet, numbers in json.loads(args.review.read_text()).items():
        for number in numbers:
            c = candidates[sheets[sheet][number - 1]]
            found.append(([metres(c["lat"], c["lon"])], c["extent_m"], f"{sheet}-{number}"))
    return found


def cmd_build(args):
    osm = Osm(args.work)
    tiles = Tiles(args.work / "tiles")
    built, dropped, how = [], collections.Counter(), collections.Counter()
    for points, extent, key in place_readings(args) + reviewed_candidates(args):
        if len(points) == 2:
            ends = tuple(points)
            how["ends read by eye"] += 1
        else:
            measured = measure(tiles, *to_lat_lon(points[0]))
            if measured:
                ends = tuple(metres(*p) for p in measured)
                how["measured on the imagery"] += 1
            else:
                # Across the nearest road, as wide as the stripes the sweep saw, or as the road usually is.
                road = osm.nearest_road(points[0])
                width = road_width(road[3]) if road else 0
                half = extent / 2 if extent and 0.4 * width <= extent <= 1.6 * width else None
                ends = across(osm, points[0], half)
                how["across the nearest road"] += 1
            if ends is None:
                dropped["no road within 12 m"] += 1
                continue
        middle = ((ends[0][0] + ends[1][0]) / 2, (ends[0][1] + ends[1][1]) / 2)
        road = osm.nearest_road(middle)
        if road is None or road[0] > SNAP_M:
            dropped["no road within 12 m"] += 1
            continue
        if osm.known_near(*ends):
            dropped["already in OSM"] += 1
            continue
        middle = ((ends[0][0] + ends[1][0]) / 2, (ends[0][1] + ends[1][1]) / 2)
        if any(math.dist(middle, ((c[0][0] + c[1][0]) / 2, (c[0][1] + c[1][1]) / 2)) < SAME_M for c, _ in built):
            dropped["found twice"] += 1
            continue
        built.append((ends, key))
    rejected = set(json.loads(args.rejected.read_text())) if args.rejected else set()
    rows = []
    for ends, key in built:
        a, b = to_lat_lon(ends[0]), to_lat_lon(ends[1])
        middle = ((a[0] + b[0]) / 2, (a[1] + b[1]) / 2)
        id_ = f"local:{uuid.uuid5(UUID_SPACE, f'{middle[0]:.5f},{middle[1]:.5f}')}"
        if id_ in rejected:
            dropped["rejected on the check sheets"] += 1
            continue
        rows.append("\t".join([id_, *(f"{v:.7f}" for v in (*a, *b)), key]))
    header = [
        "# Crossings missing from OpenStreetMap, traced from Esri World Imagery (zoom 19; Esri, Maxar, Earthstar",
        "# Geographics and the GIS User Community) by tools/trace_crossings.py, on " + time.strftime("%Y-%m-%d") + ".",
        "# Merged into pohang_crossings.tsv by fetch_crossings.py, unless OSM has a crossing within 12 m by then.",
        "# found: P… a place with traffic lights but no crossing, read by eye; S…-n a candidate of the sweep, on",
        "# contact sheet S… of the work folder, accepted by eye.",
        "# id\tlatA\tlonA\tlatB\tlonB\tfound",
    ]
    args.output.write_text("\n".join(header + rows) + "\n", encoding="utf-8", newline="\n")
    print(f"{len(rows)} crossings -> {args.output}; dropped: {dict(dropped)}; geometry: {dict(how)}")


CROP_PX = 112  # about 27 m
SHEET_SIDE = 5


def crop(tiles, lat, lon, bearing=None):
    """A square of imagery around a point; turned so that [bearing] points up, if given."""
    view = View(tiles, lat, lon, size=CROP_PX * 2)
    image = view.image if bearing is None else view.image.rotate(bearing, resample=Image.BICUBIC)
    lo = CROP_PX // 2
    return image.crop((lo, lo, lo + CROP_PX, lo + CROP_PX)), view


def contact_sheets(items, out, prefix):
    """Images of 25 numbered crops. [items] are (image, extra drawing) pairs; returns the sheet names in order."""
    out.mkdir(parents=True, exist_ok=True)
    names = []
    per_sheet = SHEET_SIDE * SHEET_SIDE
    for s in range(0, len(items), per_sheet):
        side = SHEET_SIDE * (CROP_PX + 4)
        sheet = Image.new("RGB", (side, side), (30, 30, 30))
        d = ImageDraw.Draw(sheet)
        for i, (image, draw) in enumerate(items[s:s + per_sheet]):
            x, y = (i % SHEET_SIDE) * (CROP_PX + 4) + 2, (i // SHEET_SIDE) * (CROP_PX + 4) + 2
            image = image.copy()
            draw(ImageDraw.Draw(image))
            sheet.paste(image, (x, y))
            d.rectangle((x, y, x + 16, y + 11), fill=(0, 0, 0))
            d.text((x + 2, y), str(i + 1), fill=(255, 255, 0))
        name = f"{prefix}{s // per_sheet + 1:03d}"
        sheet.save(out / f"{name}.png")
        names.append(name)
    return names


def cmd_sheets(args):
    """Candidates not in OSM, road upright, the candidate between two magenta ticks at the sides."""
    tiles = Tiles(args.work / "tiles")
    candidates = json.loads(args.candidates.read_text())
    # A run whose rhythm is weaker than this was a roof, parked cars or lane markings in nine cases out of ten.
    todo = [i for i, c in enumerate(candidates) if not c["known"] and c["repeat"] >= args.min_repeat]
    todo.sort(key=lambda i: (-candidates[i]["lat"], candidates[i]["lon"]))

    def ticks(d):
        mid = CROP_PX // 2
        d.line((0, mid, 10, mid), fill=(255, 0, 255), width=2)
        d.line((CROP_PX - 10, mid, CROP_PX, mid), fill=(255, 0, 255), width=2)

    items = []
    for i in todo:
        c = candidates[i]
        image, _ = crop(tiles, c["lat"], c["lon"], (c["across_deg"] + 90) % 180)
        items.append((image, ticks))
    names = contact_sheets(items, args.work / "sheets", "S")
    per_sheet = SHEET_SIDE * SHEET_SIDE
    index = {name: todo[k * per_sheet:(k + 1) * per_sheet] for k, name in enumerate(names)}
    (args.work / "sheets/index.json").write_text(json.dumps(index))
    print(f"{len(todo)} candidates on {len(names)} sheets in {args.work / 'sheets'}")


def cmd_check(args):
    """Every built crossing in magenta on its own crop, north up, numbered in the order of the file."""
    tiles = Tiles(args.work / "tiles")
    rows = [line.split("\t") for line in args.input.read_text(encoding="utf-8").splitlines()
            if line and not line.startswith("#")]
    items = []
    for f in rows:
        a, b = (float(f[1]), float(f[2])), (float(f[3]), float(f[4]))
        image, view = crop(tiles, (a[0] + b[0]) / 2, (a[1] + b[1]) / 2)
        shift = CROP_PX // 2
        pa = [v - shift for v in view.px(*a)]
        pb = [v - shift for v in view.px(*b)]
        items.append((image, lambda d, pa=pa, pb=pb: d.line((*pa, *pb), fill=(255, 0, 255), width=2)))
    names = contact_sheets(items, args.work / "check", "K")
    per_sheet = SHEET_SIDE * SHEET_SIDE
    index = {name: [r[0] for r in rows[k * per_sheet:(k + 1) * per_sheet]] for k, name in enumerate(names)}
    (args.work / "check/index.json").write_text(json.dumps(index))
    print(f"{len(rows)} crossings on {len(names)} sheets in {args.work / 'check'}")


# The sweep: stripes found along every car road, then looked at by eye.
#
# A zebra seen across the road is a row of white bars about 0.5 m wide and 0.5 m apart. So the brightness along a line
# across the road, averaged over 3 m along it (the bars are longer than that), repeats every 0.85-1.2 m. Lane lines
# repeat every 3 m or more, a stop line does not repeat, and the roofs beside the road are left out by looking only
# as far as the road is wide, plus a margin for OSM being off the imagery.

STEP_M = 1.0  # between two lines across the road
ALONG_M = 3.0  # each line is averaged over this much of the road
MARGIN_M = 4.0  # looked at on either side of the road, beyond its width
WINDOW_PX = 28  # about 6.7 m: the stretch in which a period is looked for
PERIODS_PX = (3.6, 4.0, 4.4, 4.8, 5.2)  # 0.85-1.25 m at 0.24 m per pixel
MIN_RUN_M = 3.0  # stripes found over at least this much of the road
MAX_SHIFT_M = 2.0  # across, between one line and the next of the same run


class Gray:
    """Tiles as grey arrays, the latest ones kept in memory."""

    def __init__(self, tiles, keep=3000):
        self.tiles, self.keep, self.arrays = tiles, keep, collections.OrderedDict()

    def get(self, x, y):
        key = (x, y)
        if key in self.arrays:
            self.arrays.move_to_end(key)
            return self.arrays[key]
        tile = self.tiles.get(x, y)
        array = None if tile is None else np.asarray(tile.convert("L"), dtype=np.float32)
        self.arrays[key] = array
        if len(self.arrays) > self.keep:
            self.arrays.popitem(last=False)
        return array

    def sample(self, gx, gy):
        """Bilinear brightness at world pixels; NaN where there is no imagery."""
        x0, y0 = int(np.floor(gx.min())) - 1, int(np.floor(gy.min())) - 1
        x1, y1 = int(np.ceil(gx.max())) + 2, int(np.ceil(gy.max())) + 2
        mosaic = np.full((y1 - y0, x1 - x0), np.nan, dtype=np.float32)
        for tx in range(x0 // 256, (x1 - 1) // 256 + 1):
            for ty in range(y0 // 256, (y1 - 1) // 256 + 1):
                array = self.get(tx, ty)
                if array is None:
                    continue
                left, top = tx * 256 - x0, ty * 256 - y0
                sx, sy = max(0, -left), max(0, -top)
                ex, ey = min(256, x1 - x0 - left), min(256, y1 - y0 - top)
                mosaic[top + sy:top + ey, left + sx:left + ex] = array[sy:ey, sx:ex]
        fx, fy = gx - x0, gy - y0
        ix, iy = np.floor(fx).astype(int), np.floor(fy).astype(int)
        dx, dy = fx - ix, fy - iy
        return (mosaic[iy, ix] * (1 - dx) * (1 - dy) + mosaic[iy, ix + 1] * dx * (1 - dy)
                + mosaic[iy + 1, ix] * (1 - dx) * dy + mosaic[iy + 1, ix + 1] * dx * dy)


def stripe_scores(profiles):
    """For each line across the road and each window along it: how much it repeats every 0.85-1.25 m (0-1), and how
    strong the bars are against the brightness there."""
    smooth = np.apply_along_axis(lambda r: np.convolve(r, np.ones(9) / 9, mode="same"), 1, profiles)
    detail = profiles - smooth
    windows = np.lib.stride_tricks.sliding_window_view(detail, WINDOW_PX, axis=1)  # lines, windows, pixels
    taper = np.hanning(WINDOW_PX).astype(np.float32)
    j = np.arange(WINDOW_PX)
    waves = np.stack([np.exp(-2j * np.pi * j / p) for p in PERIODS_PX], axis=1) * taper[:, None]
    response = np.abs(windows @ waves).max(axis=2) ** 2
    energy = (windows ** 2 * taper).sum(axis=2)
    repeat = 2 * response / (energy * taper.sum() + 1e-6)
    level = np.lib.stride_tricks.sliding_window_view(smooth, WINDOW_PX, axis=1).mean(axis=2)
    strength = np.sqrt(energy / taper.sum()) / (level + 10)
    return repeat, strength


def sweep_way(gray, way, min_repeat, min_strength):
    """Stripes found along one road, as candidates."""
    points = [np.array(world_px(p["lat"], p["lon"])) for p in way["geometry"]]
    m_per_px = metres_per_px(way["geometry"][0]["lat"])
    half_px = (road_width(way["tags"]) / 2 + MARGIN_M) / m_per_px
    across_px = np.arange(-half_px, half_px + 1)
    if len(across_px) < WINDOW_PX + 2:
        return []
    along_px = np.arange(-ALONG_M / 2 / m_per_px, ALONG_M / 2 / m_per_px + 1)
    centres, normals = [], []
    for a, b in zip(points, points[1:]):
        length = np.linalg.norm(b - a)
        if length < 1:
            continue
        u = (b - a) / length
        for s in np.arange(0, length, STEP_M / m_per_px):
            centres.append(a + u * s)
            normals.append(np.array((-u[1], u[0])))
    if not centres:
        return []
    found = []
    for start in range(0, len(centres), 200):  # a few hundred metres at a time
        c = np.array(centres[start:start + 200])
        n = np.array(normals[start:start + 200])
        u = np.stack((n[:, 1], -n[:, 0]), axis=1)
        gx = c[:, None, None, 0] + across_px[None, :, None] * n[:, None, None, 0] + along_px[None, None, :] * u[:, None, None, 0]
        gy = c[:, None, None, 1] + across_px[None, :, None] * n[:, None, None, 1] + along_px[None, None, :] * u[:, None, None, 1]
        profiles = gray.sample(gx, gy).mean(axis=2)
        if np.isnan(profiles).all():
            continue
        missing = np.isnan(profiles).any(axis=1)
        profiles = np.nan_to_num(profiles, nan=float(np.nanmean(profiles)))
        repeat, strength = stripe_scores(profiles)
        good = (repeat >= min_repeat) & (strength >= min_strength)
        good[missing] = False
        for i in range(len(c)):
            columns = np.flatnonzero(good[i])
            if len(columns) == 0:
                continue
            first, last = columns.min(), columns.max() + WINDOW_PX
            offset = (first + last) / 2 - len(across_px) / 2
            found.append({"index": start + i, "centre": c[i] + n[i] * offset, "normal": n[i],
                          "offset": offset * m_per_px, "extent": (last - first) * m_per_px,
                          "repeat": float(repeat[i][columns].max())})
    # Runs of lines along the road, close enough to each other across it.
    runs, run = [], []
    for hit in found:
        if run and (hit["index"] - run[-1]["index"] > 1 or abs(hit["offset"] - run[-1]["offset"]) > MAX_SHIFT_M):
            runs.append(run)
            run = []
        run.append(hit)
    if run:
        runs.append(run)
    candidates = []
    for run in runs:
        if len(run) * STEP_M < MIN_RUN_M:
            continue
        middle = np.mean([h["centre"] for h in run], axis=0)
        lat, lon = world_lat_lon(*middle)
        normal = run[len(run) // 2]["normal"]
        candidates.append({
            "lat": round(lat, 7), "lon": round(lon, 7), "way": way["id"], "highway": way["tags"]["highway"],
            "across_deg": round(math.degrees(math.atan2(normal[0], -normal[1])) % 180, 1),  # bearing, from north
            "along_m": round(len(run) * STEP_M, 1), "extent_m": round(float(np.median([h["extent"] for h in run])), 1),
            "repeat": round(float(np.mean([h["repeat"] for h in run])), 3),
        })
    return candidates


def in_area(way, area):
    if area is None:
        return True
    south, west, north, east = area
    return any(south <= p["lat"] <= north and west <= p["lon"] <= east for p in way["geometry"])


def cmd_detect(args):
    osm = Osm(args.work)
    gray = Gray(Tiles(args.work / "tiles"))
    area = tuple(map(float, args.area.split(","))) if args.area else None
    ways = [w for w in osm.roads if in_area(w, area)]
    # Nearby roads one after the other, so that their tiles are still in memory.
    ways.sort(key=lambda w: (int(world_px(w["geometry"][0]["lat"], 0)[1] // 2048),
                             world_px(0, w["geometry"][0]["lon"])[0]))
    candidates, started = [], time.time()
    for i, way in enumerate(ways):
        candidates += sweep_way(gray, way, args.min_repeat, args.min_strength)
        if i % 500 == 0:
            print(f"  {i}/{len(ways)} roads, {len(candidates)} candidates, {gray.tiles.fetched} tiles fetched, "
                  f"{time.time() - started:.0f} s", flush=True)
    # The same zebra seen from both halves of a divided road, or from a side street: kept once.
    candidates.sort(key=lambda c: -c["repeat"])
    kept = []
    for c in candidates:
        p = metres(c["lat"], c["lon"])
        if all(math.dist(p, metres(k["lat"], k["lon"])) >= SAME_M for k in kept):
            kept.append(c)
    traced = fetch_crossings.read_traced(args.traced) if args.traced else []
    for c in kept:
        p = metres(c["lat"], c["lon"])
        c["known"] = osm.known_near(p, p) or fetch_crossings.near_crossing(
            p, p, [(a, b) for _, a, b in traced], fetch_crossings.TRACED_DUPLICATE_M)
    args.output.write_text(json.dumps(kept), encoding="utf-8")
    print(f"{len(kept)} candidates ({sum(not c['known'] for c in kept)} neither in OSM nor traced) -> {args.output}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--work", type=pathlib.Path, required=True, help="folder outside the repo")
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("places")
    calib = sub.add_parser("calib")
    calib.add_argument("--count", type=int, default=6)
    calib.add_argument("--score", type=pathlib.Path, help="readings of the calibration images")
    build = sub.add_parser("build")
    build.add_argument("--readings", type=pathlib.Path, help="my readings of the place images")
    build.add_argument("--candidates", type=pathlib.Path, help="the output of detect")
    build.add_argument("--review", type=pathlib.Path, help="the numbers accepted on each contact sheet")
    build.add_argument("--rejected", type=pathlib.Path, help="ids of built crossings found wrong on the check sheets")
    build.add_argument("--output", type=pathlib.Path, default=pathlib.Path(__file__).parent / "imagery_crossings.tsv")
    check = sub.add_parser("check")
    check.add_argument("--input", type=pathlib.Path, default=pathlib.Path(__file__).parent / "imagery_crossings.tsv")
    detect = sub.add_parser("detect")
    detect.add_argument("--area", help="south,west,north,east; default the whole box")
    detect.add_argument("--min-repeat", type=float, default=0.45)
    detect.add_argument("--min-strength", type=float, default=0.12)
    detect.add_argument("--output", type=pathlib.Path, required=True)
    detect.add_argument("--traced", type=pathlib.Path, help="crossings already traced, like OSM's: not candidates")
    sheets = sub.add_parser("sheets")
    sheets.add_argument("--candidates", type=pathlib.Path, required=True)
    sheets.add_argument("--min-repeat", type=float, default=0.7, help="of a whole run, against 0.45 for one line")
    args = parser.parse_args()
    commands = {"places": cmd_places, "calib": cmd_calib, "build": cmd_build, "check": cmd_check, "detect": cmd_detect,
                "sheets": cmd_sheets}
    commands[args.command](args)


if __name__ == "__main__":
    main()
