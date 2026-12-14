package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val METRES_PER_DEGREE = 111_320.0

/** Metres east ([x]) and north ([y]) of some origin. */
data class Vec(val x: Double, val y: Double) {
    val length: Double get() = hypot(x, y)

    /** Degrees clockwise from true north, 0 - 360. */
    val bearing: Double get() = normalizeDegrees(Math.toDegrees(atan2(x, y)))

    operator fun minus(other: Vec) = Vec(x - other.x, y - other.y)
    infix fun dot(other: Vec) = x * other.x + y * other.y
}

/** Flat-earth offset from [from] to [to]. Good to well under 1% over a few kilometres. */
fun offsetMetres(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double) = Vec(
    x = (toLon - fromLon) * METRES_PER_DEGREE * cos(Math.toRadians((fromLat + toLat) / 2)),
    y = (toLat - fromLat) * METRES_PER_DEGREE
)

/** The point [metres] away from a position along [bearing], as latitude to longitude. */
fun destination(lat: Double, lon: Double, bearing: Double, metres: Double): Pair<Double, Double> {
    val radians = Math.toRadians(bearing)
    return Pair(
        lat + metres * cos(radians) / METRES_PER_DEGREE,
        lon + metres * sin(radians) / (METRES_PER_DEGREE * cos(Math.toRadians(lat)))
    )
}

fun normalizeDegrees(degrees: Double): Double = ((degrees % 360) + 360) % 360

/** Smallest angle between two bearings, 0 - 180. */
fun angleBetween(a: Double, b: Double): Double = abs(normalizeDegrees(a - b + 180) - 180)

/** A crossing walked in one direction, as offsets in metres from the user. */
class DirectedCrossing(
    val crossing: Crossing,
    val direction: CrossingDirection,
    val near: Vec,
    val far: Vec
) {
    val axis: Vec get() = far - near
}

fun Crossing.directedFrom(lat: Double, lon: Double): List<DirectedCrossing> {
    val a = offsetMetres(lat, lon, latA, lonA)
    val b = offsetMetres(lat, lon, latB, lonB)
    return listOf(
        DirectedCrossing(this, CrossingDirection.A_TO_B, a, b),
        DirectedCrossing(this, CrossingDirection.B_TO_A, b, a)
    )
}

/** From one kerb to the other, in metres. */
fun Crossing.axis(direction: CrossingDirection): Vec = when (direction) {
    CrossingDirection.A_TO_B -> offsetMetres(latA, lonA, latB, lonB)
    CrossingDirection.B_TO_A -> offsetMetres(latB, lonB, latA, lonA)
}

/** Metres from a position to the closest point of the crossing. */
fun Crossing.distanceFrom(lat: Double, lon: Double): Double {
    val a = offsetMetres(lat, lon, latA, lonA)
    val axis = offsetMetres(lat, lon, latB, lonB) - a
    val lengthSquared = axis dot axis
    val t = if (lengthSquared == 0.0) 0.0 else (-(a dot axis) / lengthSquared).coerceIn(0.0, 1.0)
    return Vec(a.x + t * axis.x, a.y + t * axis.y).length
}
