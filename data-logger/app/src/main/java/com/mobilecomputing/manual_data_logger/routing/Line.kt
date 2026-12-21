package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.Vec
import com.mobilecomputing.manual_data_logger.geo.destination
import com.mobilecomputing.manual_data_logger.geo.offsetMetres

data class GeoPoint(val lat: Double, val lon: Double)

/** The place of a line closest to some point: [metres] from its start, and [distance] metres away from the point. */
class OnLine(val metres: Double, val distance: Double)

fun metresBetween(a: GeoPoint, b: GeoPoint): Double = offset(a, b).length

fun offset(a: GeoPoint, b: GeoPoint): Vec = offsetMetres(a.lat, a.lon, b.lat, b.lon)

fun List<GeoPoint>.metres(): Double = zipWithNext(::metresBetween).sum()

/** The closest place of each segment of the line to [point]. */
fun List<GeoPoint>.closestTo(point: GeoPoint): List<OnLine> {
    var start = 0.0
    return zipWithNext { a, b ->
        val axis = offset(a, b)
        val toPoint = offset(a, point)
        val lengthSquared = axis dot axis
        val t = if (lengthSquared == 0.0) 0.0 else ((toPoint dot axis) / lengthSquared).coerceIn(0.0, 1.0)
        OnLine(start + t * axis.length, (toPoint - Vec(t * axis.x, t * axis.y)).length).also { start += axis.length }
    }
}

/**
 * The line moved sideways by [metres], to the right of its direction if positive, to the left if negative: one side of
 * a street, from its middle. At a bend, the corner is mitred, or cut off when it would reach further than twice [metres].
 */
fun List<GeoPoint>.offsetBy(metres: Double): List<GeoPoint> {
    if (metres == 0.0 || size < 2) return this
    val points = fold(mutableListOf<GeoPoint>()) { kept, p ->
        kept.apply { if (isEmpty() || metresBetween(last(), p) > SAME_POINT_M) add(p) }
    }
    if (points.size < 2) return this
    // To the right of each segment, one metre long.
    val sides = points.zipWithNext { a, b ->
        val along = offset(a, b)
        Vec(along.y / along.length, -along.x / along.length)
    }
    val moved = mutableListOf<GeoPoint>()
    for (i in points.indices) {
        val before = sides[maxOf(i - 1, 0)]
        val after = sides[minOf(i, sides.lastIndex)]
        val middle = Vec(before.x + after.x, before.y + after.y)
        val cos = if (middle.length < 1e-9) 0.0 else (middle dot before) / middle.length // of half the turn
        if (cos >= 1 / MAX_MITRE) {
            val reach = metres / (cos * middle.length)
            moved += points[i].moved(Vec(middle.x * reach, middle.y * reach))
        } else {
            moved += points[i].moved(Vec(before.x * metres, before.y * metres))
            moved += points[i].moved(Vec(after.x * metres, after.y * metres))
        }
    }
    return moved
}

/** The point [by] metres east and north of this one. */
fun GeoPoint.moved(by: Vec): GeoPoint {
    if (by.length == 0.0) return this
    val (lat, lon) = destination(lat, lon, by.bearing, by.length)
    return GeoPoint(lat, lon)
}

private const val SAME_POINT_M = 0.01
private const val MAX_MITRE = 2.0 // times the offset

/**
 * Which way the line goes from the place [metres] along it, as a bearing from true north: towards the place [ahead]
 * metres further, so that a small bend or a corner just ahead does not swing it. Null at the very end of the line.
 */
fun List<GeoPoint>.bearingAhead(metres: Double, ahead: Double): Double? {
    if (size < 2) return null
    val step = offset(cutAt(metres).first.last(), cutAt(metres + ahead).first.last())
    return if (step.length < MIN_BEARING_M) null else step.bearing
}

private const val MIN_BEARING_M = 1.0 // closer, the direction is noise

/** The line before and after a place [metres] from its start. Both include it. */
fun List<GeoPoint>.cutAt(metres: Double): Pair<List<GeoPoint>, List<GeoPoint>> {
    var start = 0.0
    for (i in 0 until lastIndex) {
        val length = metresBetween(this[i], this[i + 1])
        if (metres < start + length) {
            val t = ((metres - start) / length).coerceAtLeast(0.0)
            val cut = GeoPoint(
                this[i].lat + t * (this[i + 1].lat - this[i].lat),
                this[i].lon + t * (this[i + 1].lon - this[i].lon)
            )
            return Pair(take(i + 1) + cut, listOf(cut) + drop(i + 1))
        }
        start += length
    }
    return Pair(this, takeLast(1))
}
