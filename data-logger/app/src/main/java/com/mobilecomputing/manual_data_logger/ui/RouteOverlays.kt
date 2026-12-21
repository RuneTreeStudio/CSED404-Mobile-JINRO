package com.mobilecomputing.manual_data_logger.ui

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.routing.GeoPoint
import com.mobilecomputing.manual_data_logger.routing.LightStop
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.util.GeoPoint as MapPoint
import kotlin.math.abs

val ROUTE_COLOR = Color(0xFFD81B60)
private val DONE_COLOR = Color(0xFFBDA7AF)
val TRACK_COLOR = Color(0xFFF4511E)
private const val PILL_HALF_DP = 13f // half the height of a label, with its rim
private const val PILL_RIM_DP = 2f

/** What to write at a light of the route. */
class WaitMark(val place: GeoPoint, val text: String)

/** In the order of the route, which may come back to the same light. */
fun List<LightStop>.waitMarks(crossings: List<Crossing>): List<WaitMark> {
    val byId = crossings.associateBy { it.id }
    return mapNotNull { stop ->
        byId[stop.lightId]?.let {
            WaitMark(GeoPoint((it.latA + it.latB) / 2, (it.lonA + it.lonB) / 2), stop.markerText())
        }
    }
}

/** Draws as if the map was not turned, so that texts stay readable. Places then come from [onScreen]. */
fun Canvas.upright(projection: Projection, draw: () -> Unit) {
    save()
    concat(projection.invertedScaleRotateCanvasMatrix)
    draw()
    restore()
}

fun Projection.onScreen(place: MapPoint): Point {
    val turned = toPixels(place, null)
    return rotateAndScalePoint(turned.x, turned.y, null)
}

/** Goes under the crossings, so that they stay readable. */
class RouteLineOverlay(private val density: Float) : Overlay() {
    var done = emptyList<GeoPoint>()
    var left = emptyList<GeoPoint>()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun draw(canvas: Canvas, projection: Projection) {
        // What is left goes on top, where the route comes back on itself.
        drawLine(canvas, projection, done, DONE_COLOR)
        drawLine(canvas, projection, left, ROUTE_COLOR)
    }

    private fun drawLine(canvas: Canvas, projection: Projection, line: List<GeoPoint>, lineColor: Color) {
        if (line.size < 2) return
        val path = Path()
        line.forEachIndexed { i, point ->
            val at = projection.toPixels(MapPoint(point.lat, point.lon), null)
            if (i == 0) path.moveTo(at.x.toFloat(), at.y.toFloat()) else path.lineTo(at.x.toFloat(), at.y.toFloat())
        }
        for ((color, width) in listOf(Color.White to 9f, lineColor to 5f)) {
            paint.color = color.toArgb()
            paint.strokeWidth = width * density
            canvas.drawPath(path, paint)
        }
    }
}

/** The run being recorded, one line per stretch between pauses, and the saved run the user looks at, dashed. */
class TrackLineOverlay(private val density: Float) : Overlay() {
    var track = emptyList<List<GeoPoint>>()
    var preview: List<GeoPoint>? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dashes = DashPathEffect(floatArrayOf(10 * density, 6 * density), 0f)

    override fun draw(canvas: Canvas, projection: Projection) {
        preview?.let { drawLine(canvas, projection, it, ROUTE_COLOR, dashed = true) }
        track.forEach { drawLine(canvas, projection, it, TRACK_COLOR, dashed = false) }
    }

    private fun drawLine(canvas: Canvas, projection: Projection, line: List<GeoPoint>, color: Color, dashed: Boolean) {
        if (line.size < 2) return
        val path = Path()
        line.forEachIndexed { i, point ->
            val at = projection.toPixels(MapPoint(point.lat, point.lon), null)
            if (i == 0) path.moveTo(at.x.toFloat(), at.y.toFloat()) else path.lineTo(at.x.toFloat(), at.y.toFloat())
        }
        for ((ink, width) in listOf(Color.White to 8f, color to 4f)) {
            paint.color = ink.toArgb()
            paint.strokeWidth = width * density
            paint.pathEffect = if (dashed && ink == color) dashes else null
            canvas.drawPath(path, paint)
        }
    }
}

/** The chosen points, numbered, and the wait at each light. */
class RouteMarksOverlay(private val density: Float) : Overlay() {
    var points = emptyList<GeoPoint>()
    var passed = 0
    var waits = emptyList<WaitMark>()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 13 * density
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun draw(canvas: Canvas, projection: Projection) = canvas.upright(projection) {
        // Lights too close to each other at this zoom share a label, so that none hides another.
        val groups = mutableListOf<Pair<Point, MutableList<String>>>()
        for (wait in waits) {
            val at = projection.at(wait.place)
            val near = groups.find { (first, _) ->
                abs(first.x - at.x) < 52 * density && abs(first.y - at.y) < 28 * density
            }
            if (near != null) near.second += wait.text else groups += at to mutableListOf(wait.text)
        }
        // Above the light's marker, which is drawn over them: clear of it, so neither hides the other.
        val lift = (lightMarkerReachDp(projection.zoomLevel) + PILL_HALF_DP + 2) * density
        for ((at, texts) in groups) {
            label(canvas, at.x.toFloat(), at.y - lift, texts.joinToString(" · "), Color.White, ROUTE_COLOR)
        }
        points.forEachIndexed { i, point ->
            if (i < passed) return@forEachIndexed
            val at = projection.at(point)
            label(canvas, at.x.toFloat(), at.y.toFloat(), "${i + 1}", ROUTE_COLOR, Color.White)
        }
    }

    private fun Projection.at(place: GeoPoint): Point = onScreen(MapPoint(place.lat, place.lon))

    private fun label(canvas: Canvas, x: Float, y: Float, label: String, back: Color, ink: Color) {
        val height = (PILL_HALF_DP - PILL_RIM_DP) * density
        val width = maxOf(height, text.measureText(label) / 2 + 6 * density)
        fun pill(color: Color, margin: Float) {
            fill.color = color.toArgb()
            canvas.drawRoundRect(
                x - width - margin, y - height - margin, x + width + margin, y + height + margin,
                height + margin, height + margin, fill
            )
        }
        pill(ink, PILL_RIM_DP * density)
        pill(back, 0f)
        text.color = ink.toArgb()
        canvas.drawText(label, x, y - (text.ascent() + text.descent()) / 2, text)
    }
}
