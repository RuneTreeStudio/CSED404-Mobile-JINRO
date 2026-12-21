package com.mobilecomputing.manual_data_logger.ui

import android.graphics.Canvas
import android.graphics.Paint
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay

/** Where the map should look, and how close. */
data class MapFocus(val latitude: Double, val longitude: Double, val zoom: Double = 19.0)

/**
 * The lights drawn on the map: with a cycle, and those still to log.
 *
 * @property onRoute true while a route is followed: then only its lights still ahead, [pinned], stand out
 */
data class LightMarks(
    val cycles: List<CycleMarker> = emptyList(),
    val toLog: List<PlainMarker> = emptyList(),
    val pinned: List<PinnedLight> = emptyList(),
    val onRoute: Boolean = false
)

/** @property unassigned states logged without a crossing @property shown the one the user opened, if any */
data class PointMarks(val unassigned: List<TrafficLightPoint> = emptyList(), val shown: TrafficLightPoint? = null)

private const val RED = 0xFFC62828.toInt()
private const val GREEN = 0xFF2E7D32.toInt()
private const val SHOWN = 0xFF2196F3.toInt()

/** Light states drawn where they were logged: red or green dots, the one opened with a blue ring. */
class PointOverlay(private val density: Float) : Overlay() {
    var points = PointMarks()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas, projection: Projection) {
        val shown = points.shown
        for (point in points.unassigned) if (point.id != shown?.id) dot(canvas, projection, point, 6f)
        shown?.let {
            val centre = projection.toPixels(GeoPoint(it.latitude, it.longitude), null)
            fill.color = SHOWN
            canvas.drawCircle(centre.x.toFloat(), centre.y.toFloat(), 13 * density, fill)
            dot(canvas, projection, it, 8f)
        }
    }

    private fun dot(canvas: Canvas, projection: Projection, point: TrafficLightPoint, radiusDp: Float) {
        val centre = projection.toPixels(GeoPoint(point.latitude, point.longitude), null)
        fill.color = android.graphics.Color.WHITE
        canvas.drawCircle(centre.x.toFloat(), centre.y.toFloat(), (radiusDp + 2) * density, fill)
        fill.color = if (point.isRed) RED else GREEN
        canvas.drawCircle(centre.x.toFloat(), centre.y.toFloat(), radiusDp * density, fill)
    }
}
