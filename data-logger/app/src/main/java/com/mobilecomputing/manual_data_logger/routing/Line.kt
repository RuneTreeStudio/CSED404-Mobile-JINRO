package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.geo.Vec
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
