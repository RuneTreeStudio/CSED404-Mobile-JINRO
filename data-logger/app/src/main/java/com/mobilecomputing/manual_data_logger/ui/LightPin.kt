package com.mobilecomputing.manual_data_logger.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Man
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.mobilecomputing.manual_data_logger.cycle.Forecast
import kotlin.math.roundToInt

/** The figures of a pedestrian light, white, to be drawn in the colour of their lamp. */
class PinFigures(val standing: Bitmap, val walking: Bitmap)

private const val FIGURE_DP = 24f // drawn smaller, they stay sharp

/** The app's own icons of a person standing and walking, as on the session's pill, made into images for the map. */
@Composable
fun rememberPinFigures(): PinFigures? {
    val standing = rememberVectorPainter(Icons.Rounded.Man)
    val walking = rememberVectorPainter(Icons.AutoMirrored.Rounded.DirectionsWalk)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    var figures by remember { mutableStateOf<PinFigures?>(null) }
    LaunchedEffect(standing, walking, density, direction) {
        val size = (FIGURE_DP * density.density).roundToInt()
        figures = PinFigures(standing.toBitmap(size, density, direction), walking.toBitmap(size, density, direction))
    }
    return figures
}

private fun Painter.toBitmap(size: Int, density: Density, direction: LayoutDirection): Bitmap {
    val image = ImageBitmap(size, size)
    val area = Size(size.toFloat(), size.toFloat())
    CanvasDrawScope().draw(density, direction, androidx.compose.ui.graphics.Canvas(image), area) {
        draw(area, colorFilter = ColorFilter.tint(androidx.compose.ui.graphics.Color.White))
    }
    return image.asAndroidBitmap()
}

private const val FULL_RADIUS_DP = 20f
private const val COMPACT_RADIUS_DP = 13f
private const val FULL_TAIL_DP = 9f
private const val COMPACT_TAIL_DP = 7f
private const val RIM_DP = 2.5f

private const val GREEN = 0xFF2E7D32.toInt()
private const val RED = 0xFFC62828.toInt()
private const val UNKNOWN = 0xFF757575.toInt()
private const val LIT_GREEN = 0xFF5BE584.toInt() // a lamp shines brighter than the pin around it
private const val LIT_RED = 0xFFFF5A4F.toInt()
private const val HOUSING = 0xFF263238.toInt()
private const val UNLIT = 0xFF455A64.toInt()
private const val SHADOW = 0x40000000
private const val WHITE = android.graphics.Color.WHITE

/**
 * A light of the route, as a pin standing on its crossing: what the light shows now, as on the map of the Tracking tab,
 * after the mock-up the user gave. Its circle is in the colour of the light, paler when less sure (see [Trust]); in
 * it, closer in, a signal head whose top lamp shows a red standing figure and bottom lamp a green walking one, as on
 * Korean pedestrian lights, with the seconds left beside it.
 */
class LightPinPainter(private val density: Float) {
    var figures: PinFigures? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tints = HashMap<Int, PorterDuffColorFilter>()
    private val path = Path()
    private val box = RectF()

    /** The head of a pin standing at ([x], [y]), as big as [scale] makes it, for [keptPins] and taps. */
    fun head(x: Float, y: Float, detail: PinDetail, scale: Float): PinHead {
        val full = detail == PinDetail.FULL
        val radius = (if (full) FULL_RADIUS_DP else COMPACT_RADIUS_DP) * density * scale
        val tail = (if (full) FULL_TAIL_DP else COMPACT_TAIL_DP) * density * scale
        return PinHead(x, y - tail - radius, radius)
    }

    /** A pin standing at ([x], [y]), the place of its light. Not for [PinDetail.DOT]. */
    fun draw(canvas: Canvas, x: Float, y: Float, forecast: Forecast, detail: PinDetail, scale: Float) {
        val known = forecast as? Forecast.Known
        val color = when {
            known == null -> UNKNOWN
            known.isGreen -> GREEN
            else -> RED
        }
        val back = when (known?.trust) {
            null, Trust.HIGH -> color
            Trust.MEDIUM -> blend(color, 0.55f)
            Trust.LOW -> WHITE
        }
        val head = head(x, y, detail, scale)
        val r = head.radius
        val unit = density * scale

        // On the ground, under the tip.
        fill.color = SHADOW
        box.set(x - 6 * unit, y - 2 * unit, x + 6 * unit, y + 2 * unit)
        canvas.drawOval(box, fill)

        // The outline in white, then the pin in its colour.
        tail(x, y, head, widen = RIM_DP * unit)
        fill.color = WHITE
        canvas.drawPath(path, fill)
        canvas.drawCircle(head.x, head.y, r + RIM_DP * unit, fill)
        tail(x, y, head, widen = 0f)
        fill.color = if (back == WHITE) color else back
        canvas.drawPath(path, fill)
        fill.color = back
        canvas.drawCircle(head.x, head.y, r, fill)
        if (back == WHITE) {
            line.color = color
            line.strokeWidth = 1.5f * unit
            canvas.drawCircle(head.x, head.y, r, line)
        }

        // The colour running out, as the arc of the other markers.
        if (known != null) {
            line.color = if (back == WHITE) color else WHITE
            line.strokeWidth = 2 * unit
            val reach = r - 3 * unit
            box.set(head.x - reach, head.y - reach, head.x + reach, head.y + reach)
            val left = (known.secondsLeft / known.phaseSeconds).coerceIn(0.0, 1.0)
            canvas.drawArc(box, -90f, (360 * left).toFloat(), false, line)
        }

        if (detail == PinDetail.FULL) drawSignalHead(canvas, head, known, unit, forecast.markerText(), color)
        else drawFigure(canvas, head, known, unit, ink = if (back == WHITE) color else WHITE)
    }

    /** From the head down to the place of the light, [widen] beyond its edges for the outline. */
    private fun tail(x: Float, y: Float, head: PinHead, widen: Float) {
        val half = head.radius * 0.55f + widen
        val top = head.y + head.radius * 0.6f
        path.rewind()
        path.moveTo(x - half, top)
        path.lineTo(x + half, top)
        path.lineTo(x, y + widen * 0.5f)
        path.close()
    }

    private fun drawSignalHead(canvas: Canvas, head: PinHead, known: Forecast.Known?, unit: Float, label: String, color: Int) {
        val r = head.radius
        fill.color = HOUSING
        box.set(head.x - 0.46f * r, head.y - 0.74f * r, head.x + 0.46f * r, head.y + 0.74f * r)
        canvas.drawRoundRect(box, 0.3f * r, 0.3f * r, fill)
        val lamp = 0.31f * r
        val top = head.y - 0.36f * r
        val bottom = head.y + 0.36f * r
        fill.color = UNLIT
        canvas.drawCircle(head.x, top, lamp, fill)
        canvas.drawCircle(head.x, bottom, lamp, fill)
        val figures = figures
        if (known != null) {
            val y = if (known.isGreen) bottom else top
            fill.color = 0xFF101418.toInt()
            canvas.drawCircle(head.x, y, lamp, fill)
            val ink = if (known.isGreen) LIT_GREEN else LIT_RED
            val figure = if (known.isGreen) figures?.walking else figures?.standing
            if (figure != null) bitmap(canvas, figure, head.x, y, lamp * 1.9f, ink)
            else {
                fill.color = ink
                canvas.drawCircle(head.x, y, lamp * 0.7f, fill)
            }
        }

        // The seconds left, on a white label at the top right of the circle.
        text.textSize = 11 * unit
        val halfHeight = 8 * unit
        val halfWidth = maxOf(halfHeight, text.measureText(label) / 2 + 4 * unit)
        val cx = head.x + 0.78f * r
        val cy = head.y - 0.78f * r
        box.set(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight)
        fill.color = WHITE
        canvas.drawRoundRect(box, halfHeight, halfHeight, fill)
        line.color = color
        line.strokeWidth = 1.5f * unit
        canvas.drawRoundRect(box, halfHeight, halfHeight, line)
        text.color = color
        canvas.drawText(label, cx, cy - (text.ascent() + text.descent()) / 2, text)
    }

    /** Smaller, a single figure: standing on red, walking on green, a question mark if the cycle is not known. */
    private fun drawFigure(canvas: Canvas, head: PinHead, known: Forecast.Known?, unit: Float, ink: Int) {
        val figure = known?.let { if (it.isGreen) figures?.walking else figures?.standing }
        if (figure != null) {
            bitmap(canvas, figure, head.x, head.y, head.radius * 1.25f, ink)
            return
        }
        text.textSize = 13 * unit
        text.color = ink
        canvas.drawText("?", head.x, head.y - (text.ascent() + text.descent()) / 2, text)
    }

    private fun bitmap(canvas: Canvas, figure: Bitmap, x: Float, y: Float, size: Float, color: Int) {
        image.colorFilter = tints.getOrPut(color) { PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN) }
        box.set(x - size / 2, y - size / 2, x + size / 2, y + size / 2)
        canvas.drawBitmap(figure, null, box, image)
    }

    /** [color] mixed with white, [share] of it kept. */
    private fun blend(color: Int, share: Float): Int {
        fun mix(shift: Int): Int {
            val c = (color shr shift) and 0xFF
            return ((c * share + 255 * (1 - share)).toInt() and 0xFF) shl shift
        }
        return 0xFF000000.toInt() or mix(16) or mix(8) or mix(0)
    }
}
