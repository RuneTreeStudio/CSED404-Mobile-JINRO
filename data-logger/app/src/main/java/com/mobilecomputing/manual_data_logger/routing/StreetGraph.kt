package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.offsetMetres

data class GeoPoint(val lat: Double, val lon: Double)

/** A street between two junctions, as written by tools/fetch_streets.py. [line] includes both. */
class Street(
    val from: Int,
    val to: Int,
    val kind: StreetKind,
    val crossingFrom: CrossingRule,
    val crossingTo: CrossingRule,
    val line: List<GeoPoint>
)

/** How a street is crossed on foot, near one of its ends. */
sealed interface CrossingRule {
    data object Free : CrossingRule
    data object Impossible : CrossingRule
    data class AtLight(val lightId: String) : CrossingRule
}

/**
 * The streets as a pedestrian sees them. Someone follows one side of a street, and has to cross it to change side.
 * So a place is not a junction but one of its corners, between two neighbouring streets:
 *
 * - along a street, one goes from a corner of a junction to the matching corner of the next, on the same side
 * - around a junction, one goes from a corner to the next by crossing the street between them, at its light if any
 */
class StreetGraph(val junctions: List<GeoPoint>, val streets: List<Street>) {
    /** The way from one corner to another. Exactly one of [street] and [crossing] is set. */
    class Arc(val to: Int, val metres: Double, val street: Street?, val crossing: CrossingRule?)

    private val firstCorner = IntArray(junctions.size + 1)
    private val junctionOf: IntArray
    private val arcs: Array<MutableList<Arc>>

    val cornerCount: Int get() = junctionOf.size

    init {
        class End(val street: Int, val atStart: Boolean, val bearing: Double)

        val ends = List(junctions.size) { mutableListOf<End>() }
        streets.forEachIndexed { i, street ->
            ends[street.from] += End(i, true, street.line.bearingAway())
            ends[street.to] += End(i, false, street.line.asReversed().bearingAway())
        }
        ends.forEach { around -> around.sortBy { it.bearing } }

        for (j in junctions.indices) firstCorner[j + 1] = firstCorner[j] + ends[j].size
        junctionOf = IntArray(firstCorner.last())
        arcs = Array(junctionOf.size) { ArrayList(4) }

        // Corner i of a junction is just after its street i, clockwise. The one before is on the other side of it.
        val after = arrayOf(IntArray(streets.size), IntArray(streets.size))
        val before = arrayOf(IntArray(streets.size), IntArray(streets.size))
        for (j in junctions.indices) {
            val around = ends[j]
            around.forEachIndexed { i, end ->
                val right = firstCorner[j] + i
                val left = firstCorner[j] + (i + around.size - 1) % around.size
                junctionOf[right] = j
                val side = if (end.atStart) 0 else 1
                after[side][end.street] = right
                before[side][end.street] = left

                val street = streets[end.street]
                val rule = if (end.atStart) street.crossingFrom else street.crossingTo
                if (right != left && rule != CrossingRule.Impossible) {
                    arcs[left] += Arc(right, 0.0, null, rule)
                    arcs[right] += Arc(left, 0.0, null, rule)
                }
            }
        }
        streets.forEachIndexed { i, street ->
            val metres = street.line.metres()
            fun link(a: Int, b: Int) {
                arcs[a] += Arc(b, metres, street, null)
                arcs[b] += Arc(a, metres, street, null)
            }
            // What is on the right when leaving is on the left when looking back from the other end.
            link(after[0][i], before[1][i])
            link(before[0][i], after[1][i])
        }
    }

    fun arcsFrom(corner: Int): List<Arc> = arcs[corner]

    fun junctionOf(corner: Int): Int = junctionOf[corner]

    fun cornersOf(junction: Int): IntRange = firstCorner[junction] until firstCorner[junction + 1]

    fun position(corner: Int): GeoPoint = junctions[junctionOf[corner]]

    fun nearestJunction(point: GeoPoint): Int = junctions.indices.minBy { metresBetween(point, junctions[it]) }

    companion object {
        fun parseTsv(lines: Sequence<String>): StreetGraph {
            val junctions = ArrayList<GeoPoint>()
            val streets = ArrayList<Street>()
            for (line in lines) {
                if (line.isBlank() || line.startsWith("#")) continue
                val f = line.split('\t')
                if (f[0] == "N") {
                    junctions += GeoPoint(f[1].toDouble(), f[2].toDouble())
                    continue
                }
                val from = f[1].toInt()
                val to = f[2].toInt()
                val points = mutableListOf(junctions[from])
                if (f[6].isNotEmpty()) {
                    for (step in f[6].split(' ')) {
                        val (dLat, dLon) = step.split(',').map { it.toInt() / 1e5 }
                        points += GeoPoint(points.last().lat + dLat, points.last().lon + dLon)
                    }
                }
                points += junctions[to]
                streets += Street(from, to, StreetKind.valueOf(f[3]), crossingRule(f[4]), crossingRule(f[5]), points)
            }
            return StreetGraph(junctions, streets)
        }

        private fun crossingRule(code: String): CrossingRule = when (code) {
            "-", "n" -> CrossingRule.Free
            "x" -> CrossingRule.Impossible
            else -> CrossingRule.AtLight(code)
        }
    }
}

fun metresBetween(a: GeoPoint, b: GeoPoint): Double = offset(a, b).length

private fun offset(a: GeoPoint, b: GeoPoint): Vec = offsetMetres(a.lat, a.lon, b.lat, b.lon)

private fun List<GeoPoint>.metres(): Double = zipWithNext(::metresBetween).sum()

/** The direction in which a street leaves its first point. */
private fun List<GeoPoint>.bearingAway(): Double = offset(this[0], this[1]).bearing
