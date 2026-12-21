package com.mobilecomputing.manual_data_logger.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Shader
import android.view.MotionEvent
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Overlay
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/*
 * osmdroid only draws the map flat, from above. To see it as from behind the runner, the flat map is drawn in
 * perspective (GroundTilt), the taps are taken back onto it, and the map is told that it shows the larger part of itself
 * that the far ground covers, so that it loads its tiles. Pins and labels are drawn upright after it, where their place
 * is seen: tilted with the ground, they would be squashed.
 */

const val NAV_TILT_DEG = 45f
private const val MIN_TILT_DEG = 0.5f // less, the map is drawn flat
private const val ANCHOR_SHARE = 0.75f // of the free height, between the panels: the runner low, the way ahead above
private const val FADE_SHARE = 0.06f // of the height, under the panel at the top

/** An overlay whose drawings stand upright on the screen, at places of the map: labels, pins. */
interface Upright {
    /** Set by [TiltedMapView]: while the map is tilted, [Overlay.draw] draws nothing, and [drawUpright] follows the ground. */
    var tilted: Boolean

    /** Draws in the axes of the screen, at the places [places] gives. */
    fun drawUpright(canvas: Canvas, places: ScreenPlaces)
}

/** For [Overlay.draw]: over the flat map, an [Upright] overlay draws in the axes of the screen, undoing the turn of the map. */
fun Upright.drawFlat(canvas: Canvas, projection: Projection) {
    if (!tilted) canvas.upright(projection) { drawUpright(canvas, ScreenPlaces(projection, null)) }
}

/** Where places of the map are seen on the screen, with the map turned and maybe tilted. */
class ScreenPlaces(val projection: Projection, private val tilt: GroundTilt?) {
    private val pixel = Point()

    fun at(place: GeoPoint): OnScreen {
        projection.toPixels(place, pixel)
        return seen(pixel.x, pixel.y)
    }

    /** Where a tap is on the screen, given as the map's overlays get it: on the map, before it is turned. */
    fun tap(x: Float, y: Float): OnScreen = seen(x.roundToInt(), y.roundToInt())

    private fun seen(x: Int, y: Int): OnScreen {
        projection.rotateAndScalePoint(x, y, pixel)
        return tilt?.toScreen(pixel.x.toFloat(), pixel.y.toFloat()) ?: OnScreen(pixel.x.toFloat(), pixel.y.toFloat(), 1f)
    }
}

fun MapView.screenPlaces(): ScreenPlaces = ScreenPlaces(projection, (this as? TiltedMapView)?.groundTilt)

/** The credits of the map, kept flat at the bottom of the screen. */
class UprightCredits(context: Context) : CopyrightOverlay(context), Upright {
    override var tilted = false

    override fun draw(canvas: Canvas, projection: Projection) {
        if (!tilted) super.draw(canvas, projection)
    }

    override fun drawUpright(canvas: Canvas, places: ScreenPlaces) {
        // CopyrightOverlay undoes the turn of the map, which the canvas no longer has here.
        canvas.save()
        canvas.concat(places.projection.scaleRotateCanvasMatrix)
        super.draw(canvas, places.projection)
        canvas.restore()
    }
}

/**
 * A map that can lean back, as seen from behind the runner, for the navigation view of a route.
 *
 * Flat, it is a plain [MapView]: nothing changes for the rest of the app.
 */
class TiltedMapView(context: Context) : MapView(context) {
    /**
     * How far into the navigation view, from 0 to 1, so that it can be animated: 0 is flat, with the place the map
     * follows in the middle; 1 is tilted by [NAV_TILT_DEG], with that place low in the free part of the screen.
     */
    var nav = 0f
        set(value) {
            if (field == value) return
            field = value
            retilt()
        }

    private var topInset = 0f
    private var bottomInset = 0f

    /** The colour the far ground fades into at the top. */
    var fadeColor = android.graphics.Color.WHITE

    /** Null while the map is flat. Left null during the construction of the [MapView], which already asks for its size. */
    var groundTilt: GroundTilt? = null
        private set

    private val groundMatrix = Matrix()
    private val fadePaint = Paint()
    private var fadeKey: Pair<Float, Int>? = null

    /** How far the panels floating over the map reach from the top and from the bottom, in pixels. */
    fun setInsets(top: Float, bottom: Float) {
        if (top == topInset && bottom == bottomInset) return
        topInset = top
        bottomInset = bottom
        retilt()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        retilt()
    }

    private fun retilt() {
        if (width == 0 || height == 0) return
        val middle = height / 2f
        val anchorY = topInset + (height - topInset - bottomInset).coerceAtLeast(0f) * ANCHOR_SHARE
        val pivotY = middle + (anchorY - middle) * nav
        val degrees = NAV_TILT_DEG * nav
        val tilt = if (degrees < MIN_TILT_DEG) null else GroundTilt(
            degrees.toDouble(), width / 2.0, pivotY.toDouble(), GroundTilt.cameraDistanceFor(height)
        )
        groundTilt = tilt
        tilt?.let { groundMatrix.setValues(it.values) }
        // The map centres the place it follows in the middle of what it thinks it shows: moved to the pivot.
        val shown = getIntrinsicScreenRect(null)
        setMapCenterOffset((width / 2f - shown.exactCenterX()).roundToInt(), (pivotY - shown.exactCenterY()).roundToInt())
        invalidate()
    }

    /** Tilted, the screen shows more of the map than its own size: the map loads the tiles of all of it. */
    override fun getIntrinsicScreenRect(reuse: Rect?): Rect {
        val out = super.getIntrinsicScreenRect(reuse)
        val bounds = groundTilt?.groundBounds(width, height) ?: return out
        out.set(floor(bounds[0]).toInt(), floor(bounds[1]).toInt(), ceil(bounds[2]).toInt(), ceil(bounds[3]).toInt())
        return out
    }

    override fun dispatchDraw(canvas: Canvas) {
        val tilt = groundTilt
        val upright = overlays.filterIsInstance<Upright>()
        upright.forEach { it.tilted = tilt != null }
        if (tilt == null) {
            super.dispatchDraw(canvas)
            return
        }
        canvas.save()
        canvas.concat(groundMatrix)
        super.dispatchDraw(canvas)
        canvas.restore()
        drawFade(canvas)
        val places = ScreenPlaces(projection, tilt)
        upright.forEach { if ((it as Overlay).isEnabled) it.drawUpright(canvas, places) }
    }

    /** Far away the tiles are tiny, and may not be there without internet: the top fades out, as into a haze. */
    private fun drawFade(canvas: Canvas) {
        val bottom = (topInset + height * FADE_SHARE) * nav
        if (bottom < 1) return
        if (fadeKey != bottom to fadeColor) {
            fadePaint.shader = LinearGradient(0f, 0f, 0f, bottom, fadeColor, fadeColor and 0x00FFFFFF, Shader.TileMode.CLAMP)
            fadeKey = bottom to fadeColor
        }
        canvas.drawRect(0f, 0f, width.toFloat(), bottom, fadePaint)
    }

    /** Fingers on a tilted map touch the ground under them: the map gets them there. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val tilt = groundTilt ?: return super.dispatchTouchEvent(event)
        val onGround = onGround(event, tilt)
        try {
            return super.dispatchTouchEvent(onGround)
        } finally {
            onGround.recycle()
        }
    }

    /** By hand: MotionEvent.transform leaves out the perspective on recent versions of Android. */
    private fun onGround(event: MotionEvent, tilt: GroundTilt): MotionEvent {
        val count = event.pointerCount
        val properties = Array(count) { i -> MotionEvent.PointerProperties().also { event.getPointerProperties(i, it) } }
        val coords = Array(count) { i ->
            MotionEvent.PointerCoords().also {
                event.getPointerCoords(i, it)
                val ground = tilt.toGround(it.x, it.y)
                it.x = ground.x
                it.y = ground.y
            }
        }
        return MotionEvent.obtain(
            event.downTime, event.eventTime, event.action, count, properties, coords, event.metaState,
            event.buttonState, event.xPrecision, event.yPrecision, event.deviceId, event.edgeFlags, event.source,
            event.flags
        )
    }
}
