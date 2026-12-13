package com.mobilecomputing.manual_data_logger.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import kotlin.math.hypot

/** @property forecast null while it is being worked out */
data class CycleMarker(
    val lightId: String,
    val position: GeoPoint,
    val forecast: Forecast?,
    val selected: Boolean
)

private const val DETAIL_ZOOM = 17.9 // closer out, the lights of one intersection would overlap
private const val TAP_RADIUS_DP = 28f

private const val GREEN = 0xFF2E7D32.toInt()
private const val RED = 0xFFC62828.toInt()
private const val UNKNOWN = 0xFF757575.toInt()
private const val INK = 0xFF212121.toInt()
private const val WHITE = android.graphics.Color.WHITE

/**
 * Each light with its expected colour and countdown. Round is green and square is red, so that the
 * colours are not needed to tell them apart. The less reliable, the paler.
 */
class CycleOverlay(private val density: Float, private val onTap: (String) -> Unit) : Overlay() {
    var markers = emptyList<CycleMarker>()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val box = RectF()

    override fun draw(canvas: Canvas, projection: Projection) {
        val detailed = projection.zoomLevel >= DETAIL_ZOOM
        // The selected one last, so it is never hidden.
        for (marker in markers.sortedBy { it.selected }) {
            val centre = projection.toPixels(marker.position, null)
            val x = centre.x.toFloat()
            val y = centre.y.toFloat()
            if (detailed) drawDetailed(canvas, x, y, marker) else drawDot(canvas, x, y, marker)
        }
    }

    private fun drawDot(canvas: Canvas, x: Float, y: Float, marker: CycleMarker) {
        val known = marker.forecast as? Forecast.Known
        val radius = (if (marker.selected) 9 else 7) * density
        shape(canvas, x, y, radius + 2 * density, known, WHITE)
        shape(canvas, x, y, radius, known, known.background())
        outline(canvas, x, y, radius, known, known.color(), 2 * density)
    }

    private fun drawDetailed(canvas: Canvas, x: Float, y: Float, marker: CycleMarker) {
        val known = marker.forecast as? Forecast.Known
        val radius = 13 * density
        fill.color = if (marker.selected) INK else WHITE
        canvas.drawCircle(x, y, 20.5f * density, fill)
        fill.color = WHITE
        canvas.drawCircle(x, y, 18.5f * density, fill)

        if (known != null) {
            line.color = known.color()
            line.strokeWidth = 3 * density
            val reach = 16.5f * density
            box.set(x - reach, y - reach, x + reach, y + reach)
            val left = (known.secondsLeft / known.phaseSeconds).coerceIn(0.0, 1.0)
            canvas.drawArc(box, -90f, (360 * left).toFloat(), false, line)
        }
        shape(canvas, x, y, radius, known, known.background())
        if (known != null && known.trust != Trust.HIGH) outline(canvas, x, y, radius, known, known.color(), density)

        val label = marker.forecast.markerText()
        text.color = if (known == null || known.trust == Trust.HIGH) WHITE else known.color()
        text.textSize = (if (label.length > 3) 10 else 13) * density
        canvas.drawText(label, x, y - (text.ascent() + text.descent()) / 2, text)
        if (known != null) drawReliability(canvas, x, y + 27 * density, percent(known.reliability))
    }

    private fun drawReliability(canvas: Canvas, x: Float, y: Float, label: String) {
        text.textSize = 10 * density
        val half = text.measureText(label) / 2 + 4 * density
        fill.color = WHITE
        box.set(x - half, y - 7 * density, x + half, y + 7 * density)
        canvas.drawRoundRect(box, 7 * density, 7 * density, fill)
        text.color = INK
        canvas.drawText(label, x, y - (text.ascent() + text.descent()) / 2, text)
    }

    private fun Forecast.Known?.color(): Int = when {
        this == null -> UNKNOWN
        isGreen -> GREEN
        else -> RED
    }

    private fun Forecast.Known?.background(): Int = when (this?.trust) {
        null, Trust.HIGH -> color()
        Trust.MEDIUM -> (color() and 0xFFFFFF) or 0x40000000
        Trust.LOW -> WHITE
    }

    private fun shape(canvas: Canvas, x: Float, y: Float, radius: Float, known: Forecast.Known?, color: Int) {
        fill.color = color
        draw(canvas, x, y, radius, known, fill)
    }

    private fun outline(canvas: Canvas, x: Float, y: Float, radius: Float, known: Forecast.Known?, color: Int, width: Float) {
        line.color = color
        line.strokeWidth = width
        draw(canvas, x, y, radius, known, line)
    }

    private fun draw(canvas: Canvas, x: Float, y: Float, radius: Float, known: Forecast.Known?, paint: Paint) {
        if (known == null || known.isGreen) {
            canvas.drawCircle(x, y, radius, paint)
        } else {
            val half = radius * 0.85f
            box.set(x - half, y - half, x + half, y + half)
            canvas.drawRoundRect(box, radius / 4, radius / 4, paint)
        }
    }

    override fun onSingleTapConfirmed(event: MotionEvent, mapView: MapView): Boolean {
        val (marker, distance) = markers.map { marker ->
            val centre = mapView.projection.toPixels(marker.position, null)
            marker to hypot(centre.x - event.x, centre.y - event.y)
        }.minByOrNull { it.second } ?: return false
        if (distance > TAP_RADIUS_DP * density) return false
        onTap(marker.lightId)
        return true
    }
}
