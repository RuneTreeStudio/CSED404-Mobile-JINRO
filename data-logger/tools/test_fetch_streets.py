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
