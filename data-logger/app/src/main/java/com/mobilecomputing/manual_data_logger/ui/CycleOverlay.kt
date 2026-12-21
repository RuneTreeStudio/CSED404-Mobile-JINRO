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

data class CycleMarker(
    val lightId: String,
    val position: GeoPoint,
    val forecast: Forecast,
    val selected: Boolean
)

/** A light without any cycle yet. @property probable the map is not sure that there is one */
data class PlainMarker(val lightId: String, val position: GeoPoint, val probable: Boolean, val selected: Boolean)

/** A light still ahead on the route being followed. */
data class PinnedLight(val lightId: String, val position: GeoPoint)

private const val PLAIN_ZOOM = 16.5 // closer out, hundreds of grey dots would hide the map
private const val DETAIL_ZOOM = 17.0 // closer out, the lights of one intersection overlap too much
private const val TAP_RADIUS_DP = 28f
private const val DOT_REACH_DP = 11f // a selected dot, with its ring
private const val DETAILED_REACH_DP = 20.5f
private const val MIN_PIN_SCALE = 0.55f // the far pins of a tilted map, still big enough to read
private const val MAX_PIN_SCALE = 1.1f // the near ones, under the runner

private const val GREEN = 0xFF2E7D32.toInt()
private const val RED = 0xFFC62828.toInt()
private const val UNKNOWN = 0xFF757575.toInt()
private const val INK = 0xFF212121.toInt()
private const val WHITE = android.graphics.Color.WHITE

/** How far from its light a marker reaches at [zoom], in dp: what is written above the light must start further. */
fun lightMarkerReachDp(zoom: Double): Float = if (zoom >= DETAIL_ZOOM) DETAILED_REACH_DP else DOT_REACH_DP

/**
 * Each light with its expected colour and countdown, and an arc that empties as the colour runs out: closer out,
 * the arc alone. The less reliable, the paler. A small grey dot is a light to log,
 * hollow if it is only probable.
 *
 * While a route is followed, its lights still ahead stand as pins (see [LightPinPainter]), as big as the zoom and the
 * distance allow, and the other lights shrink to dots.
 */
class CycleOverlay(private val density: Float, private val onTap: (String) -> Unit) : Overlay(), Upright {
    var markers = emptyList<CycleMarker>()
    var plain = emptyList<PlainMarker>()

    /** The lights ahead on the route being followed, in its order. */
    var pinned = emptyList<PinnedLight>()

    /** True while a route is followed: only its lights stand out. */
    var onRoute = false

    val pinPainter = LightPinPainter(density)
    override var tilted = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val box = RectF()
    private var targets = emptyList<Target>() // as last drawn, for taps

    /** Where a tap opens a light: within [reach] of ([x], [y]) on the screen. */
    private class Target(val lightId: String, val x: Float, val y: Float, val reach: Float)

    override fun draw(canvas: Canvas, projection: Projection) = drawFlat(canvas, projection)

    override fun drawUpright(canvas: Canvas, places: ScreenPlaces) {
        val drawn = mutableListOf<Target>()
        if (onRoute) drawRoute(canvas, places, drawn) else drawAll(canvas, places, drawn)
        targets = drawn
    }

    private fun drawAll(canvas: Canvas, places: ScreenPlaces, drawn: MutableList<Target>) {
        val zoom = places.projection.zoomLevel
        val reach = TAP_RADIUS_DP * density
        if (zoom >= PLAIN_ZOOM) for (marker in plain) {
            val at = places.at(marker.position)
            drawPlain(canvas, at.x, at.y, marker)
            drawn += Target(marker.lightId, at.x, at.y, reach)
        }
        // The selected one last, so it is never hidden.
        for (marker in markers.sortedBy { it.selected }) {
            val at = places.at(marker.position)
            if (zoom >= DETAIL_ZOOM) drawDetailed(canvas, at.x, at.y, marker) else drawDot(canvas, at.x, at.y, marker)
            drawn += Target(marker.lightId, at.x, at.y, reach)
        }
    }

    /** The lights ahead as pins, the far ones first so that the near ones stand in front; the others as dots. */
    private fun drawRoute(canvas: Canvas, places: ScreenPlaces, drawn: MutableList<Target>) {
        val zoom = places.projection.zoomLevel
        val reach = TAP_RADIUS_DP * density
        val ahead = pinned.distinctBy { it.lightId } // a route may come back to a light
        val ids = ahead.mapTo(HashSet()) { it.lightId }
        val byId = markers.associateBy { it.lightId }
        for (marker in markers) if (marker.lightId !in ids) {
            val at = places.at(marker.position)
            drawDot(canvas, at.x, at.y, marker)
            drawn += Target(marker.lightId, at.x, at.y, reach)
        }
        class Pin(val light: PinnedLight, val at: OnScreen, val scale: Float, val detail: PinDetail, val head: PinHead)
        val placed = ahead.map { light ->
            val at = places.at(light.position)
            val scale = at.scale.coerceIn(MIN_PIN_SCALE, MAX_PIN_SCALE)
            val detail = pinDetail(zoom, at.scale)
            Pin(light, at, scale, detail, pinPainter.head(at.x, at.y, detail, scale))
        }
        val standing = placed.filter { it.detail != PinDetail.DOT }
        val kept = standing.zip(keptPins(standing.map { it.head })).filter { it.second }.mapTo(HashSet()) { it.first }
        for (pin in placed.filter { it !in kept }) {
            val forecast = byId[pin.light.lightId]?.forecast ?: Forecast.Unknown(null)
            drawDot(canvas, pin.at.x, pin.at.y, CycleMarker(pin.light.lightId, pin.light.position, forecast, false))
            drawn += Target(pin.light.lightId, pin.at.x, pin.at.y, reach)
        }
        for (pin in placed.filter { it in kept }.sortedBy { it.at.y }) {
            val forecast = byId[pin.light.lightId]?.forecast ?: Forecast.Unknown(null)
            pinPainter.draw(canvas, pin.at.x, pin.at.y, forecast, pin.detail, pin.scale)
            drawn += Target(pin.light.lightId, pin.head.x, pin.head.y, maxOf(reach, pin.head.radius + 6 * density))
        }
    }

    private fun drawPlain(canvas: Canvas, x: Float, y: Float, marker: PlainMarker) {
        fill.color = if (marker.selected) INK else WHITE
        canvas.drawCircle(x, y, (if (marker.selected) 8 else 6) * density, fill)
        fill.color = UNKNOWN
        canvas.drawCircle(x, y, 4.5f * density, fill)
        if (marker.probable) {
            fill.color = WHITE
            canvas.drawCircle(x, y, 2.5f * density, fill)
        }
    }

    /** A pale disc, and the part of the colour still to come as a slice that shrinks to nothing. */
    private fun drawDot(canvas: Canvas, x: Float, y: Float, marker: CycleMarker) {
        val known = marker.forecast as? Forecast.Known
        val radius = (if (marker.selected) 9 else 7) * density
        fill.color = if (marker.selected) INK else WHITE
        canvas.drawCircle(x, y, radius + 2 * density, fill)
        fill.color = if (known == null) UNKNOWN else (known.color() and 0xFFFFFF) or 0x40000000
        canvas.drawCircle(x, y, radius, fill)
        if (known == null) return
        // The less reliable, the paler, as in the detailed marker.
        val alpha = when (known.trust) { Trust.HIGH -> 0xFF; Trust.MEDIUM -> 0xB0; Trust.LOW -> 0x70 }
        fill.color = (known.color() and 0xFFFFFF) or (alpha shl 24)
        box.set(x - radius, y - radius, x + radius, y + radius)
        canvas.drawArc(box, -90f, (360 * known.left()).toFloat(), true, fill)
    }

    private fun Forecast.Known.left(): Double = (secondsLeft / phaseSeconds).coerceIn(0.0, 1.0)

    private fun drawDetailed(canvas: Canvas, x: Float, y: Float, marker: CycleMarker) {
        val known = marker.forecast as? Forecast.Known
        val radius = 13 * density
        fill.color = if (marker.selected) INK else WHITE
        canvas.drawCircle(x, y, DETAILED_REACH_DP * density, fill)
        fill.color = WHITE
        canvas.drawCircle(x, y, 18.5f * density, fill)

        if (known != null) {
            line.color = known.color()
            line.strokeWidth = 3 * density
            val reach = 16.5f * density
            box.set(x - reach, y - reach, x + reach, y + reach)
            canvas.drawArc(box, -90f, (360 * known.left()).toFloat(), false, line)
        }
        shape(canvas, x, y, radius, known.background())
        if (known != null && known.trust != Trust.HIGH) outline(canvas, x, y, radius, known.color(), density)

        val label = marker.forecast.markerText()
        text.color = if (known == null || known.trust == Trust.HIGH) WHITE else known.color()
        text.textSize = (if (label.length > 3) 10 else 13) * density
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

    private fun shape(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        fill.color = color
        canvas.drawCircle(x, y, radius, fill)
    }

    private fun outline(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, width: Float) {
        line.color = color
        line.strokeWidth = width
        canvas.drawCircle(x, y, radius, line)
    }

    /** Compared on the screen, where the pins stand above their lights. The last one drawn is on top. */
    override fun onSingleTapConfirmed(event: MotionEvent, mapView: MapView): Boolean {
        val tap = mapView.screenPlaces().tap(event.x, event.y)
        val target = targets.asReversed()
            .map { it to hypot(it.x - tap.x, it.y - tap.y) }
            .filter { (target, distance) -> distance <= target.reach }
            .minByOrNull { it.second }?.first ?: return false
        onTap(target.lightId)
        return true
    }
}
