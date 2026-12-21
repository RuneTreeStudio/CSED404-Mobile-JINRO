import math
import unittest

import fetch_streets
from fetch_streets import LAT_M, LON_M


def way(id_, highway, nodes, **tags):
    """Nodes are (id, metres east, metres north)."""
    return {
        "type": "way", "id": id_, "tags": {"highway": highway, **tags},
        "nodes": [n[0] for n in nodes],
        "geometry": [{"lat": 36.03 + y / LAT_M, "lon": 129.36 + x / LON_M} for _, x, y in nodes],
    }


def kerbs(x1, y1, x2, y2):
    east, north = 129.36 * LON_M, 36.03 * LAT_M
    return (east + x1, north + y1), (east + x2, north + y2)


M = (0, 0, 0)
NORTH, SOUTH, EAST, WEST = (1, 0, 200), (2, 0, -200), (3, 200, 0), (4, -200, 0)


class FetchStreetsTest(unittest.TestCase):
    def streets(self, ways, crossings=()):
        """Each street as kind, and how it is crossed at M."""
        rows = [r.split("\t") for r in fetch_streets.build(ways, list(crossings))]
        junctions = [(float(r[1]), float(r[2])) for r in rows if r[0] == "N"]
        middle = min(range(len(junctions)), key=lambda i: math.dist(junctions[i], (36.03, 129.36)))
        return sorted((r[3], r[4] if int(r[1]) == middle else r[5]) for r in rows if r[0] == "E")

    def crossroads(self, crossings=()):
        return self.streets([way(1, "primary", [SOUTH, M, NORTH]), way(2, "residential", [WEST, M, EAST])], crossings)

    def test_a_light_belongs_to_the_street_it_crosses(self):
        light = ("osm:way/9", *kerbs(-8, 12, 8, 12))  # over the main road, just north of the junction
        self.assertEqual(
            self.crossroads([light]), [("MAIN", "osm:way/9"), ("MAIN", "x"), ("QUIET", "-"), ("QUIET", "-")]
        )

    def test_a_crossing_too_far_from_the_junction_does_not_count(self):
        self.assertEqual(self.crossroads([("osm:way/9", *kerbs(-8, 60, 8, 60))]).count(("MAIN", "x")), 2)

    def test_a_crossing_beside_the_street_does_not_cross_it(self):
        self.assertEqual(self.crossroads([("osm:way/9", *kerbs(10, 4, 10, 20))]).count(("MAIN", "x")), 2)

    def test_the_light_is_found_after_a_small_junction(self):
        car_park = (5, 0, 8)
        ways = [
            way(1, "primary", [SOUTH, M, car_park, NORTH]),
            way(2, "residential", [WEST, M, EAST]),
            way(3, "service", [car_park, (6, 50, 8)]),
        ]
        light = ("osm:way/9", *kerbs(-8, 15, 8, 15))
        self.assertIn(("MAIN", "osm:way/9"), self.streets(ways, [light]))

    def test_a_crossing_set_back_at_another_junction_is_crossed_there_only(self):
        kerb_w, kerb_e = (5, -8, 20), (6, 8, 20)
        ways = [
            way(1, "primary", [SOUTH, M, (7, 0, 20), NORTH]),
            way(2, "residential", [WEST, M, EAST]),
            way(3, "footway", [kerb_w, (7, 0, 20), kerb_e], footway="crossing"),
        ]
        light = ("osm:way/3", *kerbs(-8, 20, 8, 20))
        streets = self.streets(ways, [light])
        self.assertIn(("MAIN", "x"), streets)  # not in the middle of the crossroads
        self.assertNotIn(("MAIN", "osm:way/3"), streets)
        rows = [r.split("\t") for r in fetch_streets.build(ways, [light])]
        self.assertTrue(any(r[0] == "E" and r[3] == "MAIN" and "osm:way/3" in r[4:6] for r in rows))  # but there

    def offsets(self, ways, crossings=()):
        """How far from its line one walks, by kind of street."""
        rows = [r.split("\t") for r in fetch_streets.build(ways, list(crossings))]
        found = {}
        for r in rows:
            if r[0] == "E":
                found.setdefault(r[3], set()).add(float(r[6]))
        return found

    def test_one_walks_on_the_pavement_measured_at_a_crossing(self):
        light = ("osm:way/9", *kerbs(-10, 12, 10, 12))  # 20 m from kerb to kerb
        offsets = self.offsets([way(1, "primary", [SOUTH, M, NORTH]), way(2, "residential", [WEST, M, EAST])], [light])
        self.assertEqual(offsets["MAIN"], {10 + fetch_streets.PAVEMENT_M})
        self.assertEqual(offsets["QUIET"], {fetch_streets.HALF_WIDTH_M["QUIET", False]})  # at the edge, no pavement

    def test_each_line_of_a_road_drawn_twice_takes_its_own_kerb(self):
        west, east = (10, -5, 0), (11, 5, 0)
        ways = [
            way(1, "primary", [(20, -5, 200), west, (21, -5, -200)], oneway="yes"),
            way(2, "primary", [(22, 5, -200), east, (23, 5, 200)], oneway="yes"),
            way(3, "residential", [WEST, west, east, EAST]),
        ]
        light = ("osm:way/9", *kerbs(-12, 20, 12, 20))  # over both, 7 m from each line to the nearer kerb
        self.assertEqual(self.offsets(ways, [light])["MAIN"], {7 + fetch_streets.PAVEMENT_M})

    def test_without_a_crossing_the_lanes_give_the_width(self):
        ways = [way(1, "primary", [SOUTH, M, NORTH], lanes="4"), way(2, "residential", [WEST, M, EAST])]
        self.assertEqual(self.offsets(ways)["MAIN"], {4 * fetch_streets.LANE_M / 2 + fetch_streets.PAVEMENT_M})

    def test_without_anything_a_road_has_the_width_of_its_kind(self):
        offsets = self.offsets([way(1, "primary", [SOUTH, M, NORTH]), way(2, "residential", [WEST, M, EAST])])
        self.assertEqual(offsets["MAIN"], {fetch_streets.HALF_WIDTH_M["MAIN", False] + fetch_streets.PAVEMENT_M})

    def test_a_sidewalk_drawn_beside_a_road_is_where_one_walks(self):
        ways = [
            way(1, "primary", [SOUTH, M, NORTH]),
            way(2, "residential", [WEST, M, EAST]),
            way(3, "footway", [(5, -150, 6), (6, -20, 6)], footway="sidewalk"),
        ]
        light = ("osm:way/9", *kerbs(-10, 12, 10, 12))
        self.assertEqual(self.offsets(ways, [light])["QUIET"], {6.0})

    def test_one_walks_on_a_path_itself(self):
        offsets = self.offsets([way(1, "footway", [SOUTH, M, NORTH]), way(2, "residential", [WEST, M, EAST])])
        self.assertEqual(offsets["PATH"], {0.0})

    def medians(self, ways):
        """The median column, by kind of street."""
        found = {}
        for r in (r.split("\t") for r in fetch_streets.build(ways, [])):
            if r[0] == "E":
                found.setdefault(r[3], set()).add(r[7])
        return found

    def road_drawn_twice(self, *more):
        """Southbound 5 m west of the middle, northbound 5 m east, as cars drive on the right."""
        west, east = (10, -5, 0), (11, 5, 0)
        return [
            way(1, "primary", [(20, -5, 200), west, (21, -5, -200)], oneway="yes"),
            way(2, "primary", [(22, 5, -200), east, (23, 5, 200)], oneway="yes"),
            way(3, "residential", [WEST, west, east, EAST]),
            *more,
        ]

    def test_between_the_two_lines_of_a_road_there_is_no_pavement(self):
        # The other line is on the left of each, 10 m away: the middle of the road is 5 m from each.
        self.assertEqual(self.medians(self.road_drawn_twice())["MAIN"], {"L5.0"})

    def test_a_service_road_beside_a_road_is_not_its_other_line(self):
        frontage = way(4, "service", [(24, -14, -200), (25, -14, 200)], oneway="yes")
        link = way(5, "service", [(25, -14, 200), (20, -5, 200)])
        self.assertEqual(self.medians(self.road_drawn_twice(frontage, link))["MAIN"], {"L5.0"})

    def test_a_road_drawn_once_has_pavements_on_both_sides(self):
        medians = self.medians([way(1, "primary", [SOUTH, M, NORTH]), way(2, "residential", [WEST, M, EAST])])
        self.assertEqual(medians["MAIN"], {"-"})

    def test_only_streets_one_may_walk_along_are_kept(self):
        ways = [
            way(1, "residential", [WEST, M, EAST]),
            way(2, "motorway", [M, NORTH]),
            way(3, "trunk", [M, SOUTH], motorroad="yes"),
            way(4, "service", [M, (7, 50, 50)], access="private"),
        ]
        self.assertEqual({kind for kind, _ in self.streets(ways)}, {"QUIET"})


if __name__ == "__main__":
    unittest.main()
