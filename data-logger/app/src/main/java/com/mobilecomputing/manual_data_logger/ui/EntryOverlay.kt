package com.mobilecomputing.manual_data_logger.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

private val ENTRY_COLOR = Color(0xFF2196F3)
const val BLINK_MS = 900L
private const val HANDLE_DP = 11f
private const val GRAB_DP = 32f // a finger is wider than the handle

/**
 * Shows which crossing the light just recorded went to, with a blue halo that blinks, and the new crossing the user
 * places by dragging its ends.
 *
 * @param onMove gets the end dragged (0 or 1) and where it is now
 */
class EntryOverlay(
    private val density: Float,
    private val onMove: (Int, Double, Double) -> Unit
) : Overlay() {
    /** Blinks while set. */
    var blinking: Crossing? = null
    var draft: EntryStep.Drawing? = null
    private var dragged: Int? = null

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas, projection: Projection) {
        blinking?.let { drawHalo(canvas, projection, it) }
        draft?.let { drawDraft(canvas, projection, it) }
    }

    private fun drawHalo(canvas: Canvas, projection: Projection, crossing: Crossing) {
        val a = projection.toPixels(GeoPoint(crossing.latA, crossing.lonA), null)
        val b = projection.toPixels(GeoPoint(crossing.latB, crossing.lonB), null)
        // From faint to strong and back, smoothly.
        val phase = (SystemClock.uptimeMillis() % BLINK_MS) / BLINK_MS.toDouble()
        val strength = (1 - cos(2 * PI * phase)) / 2
        line.color = ENTRY_COLOR.copy(alpha = (0.15 + 0.5 * strength).toFloat()).toArgb()
        line.strokeWidth = (22 + 10 * strength).toFloat() * density
        canvas.drawLine(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat(), line)
    }

    private fun drawDraft(canvas: Canvas, projection: Projection, draft: EntryStep.Drawing) {
        val a = projection.toPixels(GeoPoint(draft.a.lat, draft.a.lon), null)
        val b = projection.toPixels(GeoPoint(draft.b.lat, draft.b.lon), null)
        line.color = android.graphics.Color.WHITE
        line.strokeWidth = 12 * density
        canvas.drawLine(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat(), line)
        line.color = ENTRY_COLOR.toArgb()
        line.strokeWidth = 8 * density
        canvas.drawLine(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat(), line)
        for ((end, point) in listOf(a, b).withIndex()) {
            val radius = HANDLE_DP * density * if (end == dragged) 1.3f else 1f
            fill.color = ENTRY_COLOR.toArgb()
            canvas.drawCircle(point.x.toFloat(), point.y.toFloat(), radius + 3 * density, fill)
            fill.color = android.graphics.Color.WHITE
            canvas.drawCircle(point.x.toFloat(), point.y.toFloat(), radius, fill)
        }
    }

    /** Takes the gesture only when it starts on an end, so the map still pans and zooms elsewhere. */
    override fun onTouchEvent(event: MotionEvent, mapView: MapView): Boolean {
        val draft = draft ?: return false
        val projection = mapView.projection
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val ends = listOf(draft.a, draft.b).map { projection.toPixels(GeoPoint(it.lat, it.lon), null) }
                dragged = ends
                    .map { hypot(it.x - event.x, it.y - event.y) }
                    .withIndex()
                    .filter { it.value <= GRAB_DP * density }
                    .minByOrNull { it.value }
                    ?.index
                if (dragged != null) mapView.invalidate()
                return dragged != null
            }
            MotionEvent.ACTION_MOVE -> {
                val end = dragged ?: return false
                val point = projection.fromPixels(event.x.toInt(), event.y.toInt())
                val moved = com.mobilecomputing.manual_data_logger.routing.GeoPoint(point.latitude, point.longitude)
                this.draft = if (end == 0) draft.copy(a = moved) else draft.copy(b = moved)
                onMove(end, point.latitude, point.longitude)
                mapView.invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = dragged != null
                dragged = null
                if (was) mapView.invalidate()
                return was
            }
        }
        return dragged != null
    }
}
