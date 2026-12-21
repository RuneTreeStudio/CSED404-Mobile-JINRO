package com.mobilecomputing.manual_data_logger.ui

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** A place on the screen, and how big something on the ground looks there: 1 at the pivot, less further away. */
data class OnScreen(val x: Float, val y: Float, val scale: Float)

/**
 * The flat map seen at an angle, as from behind the runner: it leans back by [degrees] around the horizontal line through
 * ([pivotX], [pivotY]), which stays in place, and is seen in perspective from [cameraDistance] pixels in front of the
 * screen. What is above the pivot goes away and gets smaller, what is below comes closer.
 *
 * In pixels of the view, with no Android types: [values] and [inverse] are in the order of android.graphics.Matrix.
 */
class GroundTilt(degrees: Double, val pivotX: Double, val pivotY: Double, val cameraDistance: Double) {
    private val cos = cos(Math.toRadians(degrees))
    private val k = sin(Math.toRadians(degrees)) / cameraDistance

    /** From the flat map to the screen. */
    val values: FloatArray = doubleArrayOf(
        1.0, -pivotX * k, pivotX * pivotY * k,
        0.0, cos - pivotY * k, pivotY * (1 - cos) + pivotY * pivotY * k,
        0.0, -k, 1 + pivotY * k
    ).map { it.toFloat() }.toFloatArray()

    /** From the screen to the flat map. */
    val inverse: FloatArray = invert(values)

    /** How high on the screen the ground would end, infinitely far away. Above the screen, unless tilted too much. */
    val horizonY: Double = if (k == 0.0) Double.NEGATIVE_INFINITY else pivotY - cos / k

    /** Where a point of the flat map is seen on the screen. */
    fun toScreen(x: Float, y: Float): OnScreen = apply(values, x, y)

    /** The point of the flat map seen at a point of the screen. Its [OnScreen.scale] means nothing. */
    fun toGround(x: Float, y: Float): OnScreen = apply(inverse, x, y)

    /**
     * The part of the flat map that the screen shows, as left, top, right, bottom: wider and much taller than the screen,
     * since the far ground at the top is seen smaller. The map has to load it all.
     */
    fun groundBounds(width: Int, height: Int): FloatArray {
        val top = max(0.0, horizonY + height * HORIZON_MARGIN).toFloat() // never the ground beyond the horizon
        val corners = listOf(0f to top, width.toFloat() to top, 0f to height.toFloat(), width.toFloat() to height.toFloat())
            .map { (x, y) -> toGround(x, y) }
        return floatArrayOf(
            min(0f, corners.minOf { it.x }),
            min(0f, corners.minOf { it.y }),
            max(width.toFloat(), corners.maxOf { it.x }),
            max(height.toFloat(), corners.maxOf { it.y })
        )
    }

    companion object {
        private const val FIELD_OF_VIEW_DEG = 36.87 // the height of the screen, seen from the camera, as in MapLibre
        private const val HORIZON_MARGIN = 0.05 // of the height: the ground drawn stops this far under the horizon

        /** From where the screen is seen: closer, the perspective is stronger. */
        fun cameraDistanceFor(height: Int): Double = height / 2.0 / tan(Math.toRadians(FIELD_OF_VIEW_DEG / 2))

        private fun apply(m: FloatArray, x: Float, y: Float): OnScreen {
            val w = m[6] * x + m[7] * y + m[8]
            return OnScreen((m[0] * x + m[1] * y + m[2]) / w, (m[3] * x + m[4] * y + m[5]) / w, 1 / w)
        }

        private fun invert(m: FloatArray): FloatArray {
            val a = m.map { it.toDouble() }
            val c00 = a[4] * a[8] - a[5] * a[7]
            val c01 = a[5] * a[6] - a[3] * a[8]
            val c02 = a[3] * a[7] - a[4] * a[6]
            val det = a[0] * c00 + a[1] * c01 + a[2] * c02
            return doubleArrayOf(
                c00, a[2] * a[7] - a[1] * a[8], a[1] * a[5] - a[2] * a[4],
                c01, a[0] * a[8] - a[2] * a[6], a[2] * a[3] - a[0] * a[5],
                c02, a[1] * a[6] - a[0] * a[7], a[0] * a[4] - a[1] * a[3]
            ).map { (it / det).toFloat() }.toFloatArray()
        }
    }
}
