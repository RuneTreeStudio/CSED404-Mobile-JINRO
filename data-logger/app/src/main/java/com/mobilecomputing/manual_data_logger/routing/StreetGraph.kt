package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.Vec
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A street between two junctions, as written by tools/fetch_streets.py. [line] includes both.
 *
 * @property offset how far from [line] one walks, in metres, on either side: on the pavement of a road, at the edge of a
 * street without one, on the line itself for a path. It only serves to draw routes where the runner goes.
 * @property median if it is one line of a road drawn twice, the side of the other line, where there is no pavement
 */
class Street(
    val from: Int,
    val to: Int,
    val kind: StreetKind,
    val crossingFrom: CrossingRule,
    val crossingTo: CrossingRule,
    val line: List<GeoPoint>,
    val offset: Double = 0.0,
    val median: Median? = null
) {
    /** Whether one can walk along the side on the right, looking from [from] to [to], or along the other one. */
    fun hasPavement(right: Boolean): Boolean = median?.right != right

    /** How far from [line] that side is drawn: its pavement, or the middle of the road. */
    fun offsetOn(right: Boolean): Double = median?.takeIf { it.right == right }?.offset ?: offset
}

/**
 * Of a road drawn as two one-way lines, one for each direction: the other line is on the [right] of this one, looking
 * from its start to its end, or on its left, and the middle of the road is [offset] metres away. One does not walk there.
 */
class Median(val right: Boolean, val offset: Double)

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
 *
 * The search only needs the junctions. To draw a route, a corner is also a place on the ground, its [kerb], and a
 * street is walked along the [pavement] of one side.
 */
class StreetGraph(val junctions: List<GeoPoint>, val streets: List<Street>) {
    /**
     * The way from one corner to another. Exactly one of [street] and [crossing] is set.
     *
     * @property right along a street, whether it goes on its right side, looking from its start to its end
     */
    class Arc(
        val to: Int,
        val metres: Double,
        val street: Street?,
        val crossing: CrossingRule?,
        val right: Boolean = false
    )

    private val firstCorner = IntArray(junctions.size + 1)
    private val junctionOf: IntArray
    private val arcs: Array<MutableList<Arc>>

    // By end of a street (0 for its start), then by street: the corners on either side of it.
    private val after = arrayOf(IntArray(streets.size), IntArray(streets.size))
    private val before = arrayOf(IntArray(streets.size), IntArray(streets.size))

    // By corner: the street just before it clockwise, whether it leaves the junction from its start, and in which
    // direction.
    private val streetBefore: IntArray
    private val startBefore: BooleanArray
    private val bearingBefore: DoubleArray

    private val indexOf = HashMap<Street, Int>(streets.size * 2).apply { streets.forEachIndexed { i, s -> put(s, i) } }

    // Worked out when a route is drawn. Two threads may fill the same place at once: both find the same value.
    private val kerbs: Array<GeoPoint?>
    private val sides = arrayOfNulls<List<GeoPoint>>(streets.size * 2)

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
        streetBefore = IntArray(junctionOf.size)
        startBefore = BooleanArray(junctionOf.size)
        bearingBefore = DoubleArray(junctionOf.size)
        kerbs = arrayOfNulls(junctionOf.size)

        // Corner i of a junction is just after its street i, clockwise. The one before is on the other side of it.
        for (j in junctions.indices) {
            val around = ends[j]
            around.forEachIndexed { i, end ->
                val right = firstCorner[j] + i
                val left = firstCorner[j] + (i + around.size - 1) % around.size
                junctionOf[right] = j
                streetBefore[right] = end.street
                startBefore[right] = end.atStart
                bearingBefore[right] = end.bearing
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
            fun link(a: Int, b: Int, right: Boolean) {
                if (!street.hasPavement(right)) return // the middle of a road drawn twice
                arcs[a] += Arc(b, metres, street, null, right)
                arcs[b] += Arc(a, metres, street, null, right)
            }
            // What is on the right when leaving is on the left when looking back from the other end.
            link(after[0][i], before[1][i], right = true)
            link(before[0][i], after[1][i], right = false)
        }
    }

    fun arcsFrom(corner: Int): List<Arc> = arcs[corner]

    fun junctionOf(corner: Int): Int = junctionOf[corner]

    fun cornersOf(junction: Int): IntRange = firstCorner[junction] until firstCorner[junction + 1]

    /** The corners that someone on a street, on either side with a pavement, gets to at one of its ends. */
    fun cornersBeside(street: Int, atStart: Boolean): Set<Int> {
        val end = if (atStart) 0 else 1
        // At its start, what is after the street, clockwise, is on its right. At its end, on its left.
        val onRight = if (atStart) after[0][street] else before[1][street]
        val onLeft = if (atStart) before[0][street] else after[1][street]
        val s = streets[street]
        return setOfNotNull(onRight.takeIf { s.hasPavement(true) }, onLeft.takeIf { s.hasPavement(false) })
            .ifEmpty { setOf(before[end][street], after[end][street]) }
    }

    /** Where the search places a corner: in the middle of its junction. */
    fun position(corner: Int): GeoPoint = junctions[junctionOf[corner]]

    fun nearestJunction(point: GeoPoint): Int = junctions.indices.minBy { metresBetween(point, junctions[it]) }

    /**
     * Where someone at [corner] stands, to draw it: where the pavements of its two streets meet, on the side of each
     * that faces the other. That is the junction itself between paths.
     */
    fun kerb(corner: Int): GeoPoint = kerbs[corner] ?: findKerb(corner).also { kerbs[corner] = it }

    private fun findKerb(corner: Int): GeoPoint {
        val junction = junctionOf[corner]
        val centre = junctions[junction]
        val count = firstCorner[junction + 1] - firstCorner[junction]
        val next = firstCorner[junction] + (corner - firstCorner[junction] + 1) % count
        // Looking away from the junction, the corner is on the right of the street before it, on the left of the next:
        // on their right or left looking from their start, depending on the end they leave from.
        val reach = streets[streetBefore[corner]].offsetOn(right = startBefore[corner])
        val nextReach = streets[streetBefore[next]].offsetOn(right = !startBefore[next])
        if (reach == 0.0 && nextReach == 0.0) return centre
        val ahead = towards(bearingBefore[corner])
        val nextAhead = towards(bearingBefore[next])
        val side = Vec(ahead.y * reach, -ahead.x * reach)
        val nextSide = Vec(-nextAhead.y * nextReach, nextAhead.x * nextReach)
        val between = Vec((side.x + nextSide.x) / 2, (side.y + nextSide.y) / 2)
        val sine = ahead.x * nextAhead.y - ahead.y * nextAhead.x
        // Nearly in line, or back on the same street at a dead end: the pavements do not meet.
        if (abs(sine) < MIN_SINE) return centre.moved(between)
        val gap = nextSide - side
        val along = (gap.x * nextAhead.y - gap.y * nextAhead.x) / sine
        val meeting = Vec(side.x + along * ahead.x, side.y + along * ahead.y)
        // At a sharp corner, the pavements would only meet far beyond it.
        return centre.moved(if (meeting.length > KERB_REACH * maxOf(reach, nextReach)) between else meeting)
    }

    /**
     * What someone going along [arc] from [from] walks, to draw it, from kerb to kerb: the pavement of one side of its
     * street, or across the street.
     */
    fun pavement(from: Int, arc: Arc): List<GeoPoint> {
        val street = arc.street ?: return listOf(kerb(from), kerb(arc.to))
        val key = 2 * indexOf.getValue(street) + if (arc.right) 1 else 0
        val reach = street.offsetOn(arc.right)
        val side = sides[key] ?: street.line.offsetBy(if (arc.right) reach else -reach).also { sides[key] = it }
        val forward = street.from == junctionOf[from]
        val ahead = if (forward) side else side.asReversed()
        val start = position(from)
        val end = position(arc.to)
        val near = NEAR_JUNCTION * reach
        val inner = ahead.subList(1, ahead.size - 1)
            .filter { metresBetween(it, start) >= near && metresBetween(it, end) >= near }
        return listOf(kerb(from)) + inner + kerb(arc.to)
    }

    /**
     * From [start], [metres] along [street], to [corner] at one of its ends: along the pavement of the side of that
     * corner. The first point after [start] is the place beside it on the pavement.
     */
    fun access(start: GeoPoint, street: Int, metres: Double, corner: Int): List<GeoPoint> {
        val s = streets[street]
        val atStart = corner == after[0][street] || corner == before[0][street]
        val right = if (atStart) corner == after[0][street] else corner == before[1][street]
        val reach = s.offsetOn(right)
        val (toStart, toEnd) = s.line.cutAt(metres)
        val side = (if (atStart) toStart else toEnd).offsetBy(if (right) reach else -reach)
        val ahead = if (atStart) side.asReversed() else side
        val end = position(corner)
        val near = NEAR_JUNCTION * reach
        val kept = ahead.dropLast(1).filterIndexed { i, point -> i == 0 || metresBetween(point, end) >= near }
        return listOf(start) + kept + kerb(corner)
    }

    companion object {
        private val MIN_SINE = sin(Math.toRadians(20.0))
        private const val KERB_REACH = 3.0 // times the wider offset
        private const val NEAR_JUNCTION = 1.5 // times the offset: closer, a point of a pavement may go past its kerb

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
                val steps = f.getOrElse(8) { "" }
                if (steps.isNotEmpty()) {
                    for (step in steps.split(' ')) {
                        val (dLat, dLon) = step.split(',').map { it.toInt() / 1e5 }
                        points += GeoPoint(points.last().lat + dLat, points.last().lon + dLon)
                    }
                }
                points += junctions[to]
                streets += Street(
                    from, to, StreetKind.valueOf(f[3]), crossingRule(f[4]), crossingRule(f[5]), points, f[6].toDouble(),
                    median(f[7])
                )
            }
            return StreetGraph(junctions, streets)
        }

        private fun median(code: String): Median? =
            if (code == "-") null else Median(right = code[0] == 'R', offset = code.substring(1).toDouble())

        private fun crossingRule(code: String): CrossingRule = when (code) {
            "-", "n" -> CrossingRule.Free
            "x" -> CrossingRule.Impossible
            else -> CrossingRule.AtLight(code)
        }
    }
}

/** The direction in which a street leaves its first point. */
private fun List<GeoPoint>.bearingAway(): Double = offset(this[0], this[1]).bearing

/** One metre east and north, in the direction of [bearing]. */
private fun towards(bearing: Double): Vec = Vec(sin(Math.toRadians(bearing)), cos(Math.toRadians(bearing)))
