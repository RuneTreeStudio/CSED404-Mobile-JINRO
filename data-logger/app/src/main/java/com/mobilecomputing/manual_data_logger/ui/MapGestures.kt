package com.mobilecomputing.manual_data_logger.ui

import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.MotionEvent
import android.view.animation.DecelerateInterpolator
import org.osmdroid.views.MapView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.log2

/** Two fingers move a little while zooming: the map only turns once they have twisted by [START_DEG]. */
class TwistGate {
    private var twisted = 0f
    private var started = false

    /**
     * How far to turn the map for [delta] more degrees of twist, or null while the gesture may still be a zoom.
     * The map starts from where it is, rather than jumping by the whole twist.
     */
    fun onTwist(delta: Float): Float? {
        if (started) return delta
        twisted += delta
        if (abs(twisted) < START_DEG) return null
        started = true
        return 0f
    }

    fun reset() {
        twisted = 0f
        started = false
    }

    companion object {
        const val START_DEG = 15f
    }
}

/**
 * Turns the map with two fingers, and gives its turns and zooms some momentum: let go while turning or pinching, it goes
 * on a little and slows down. osmdroid zooms by itself, only the momentum is added. [onTurned] is called each time the
 * user turns it.
 *
 * The fingers are read where they are on the screen. The map's overlays get them where they are on the turned map: each
 * turn would then change the angle measured next, and a slow twist would make the map shake back and forth.
 */
class MapGestures(private val map: MapView, private val onTurned: () -> Unit) {
    private val gate = TwistGate()
    private var lastAngle: Float? = null // of the line between the two fingers
    private var turning = false
    private var speed = 0f // degrees per millisecond, smoothed over the last moves
    private var lastMs = 0L
    private var spin: ValueAnimator? = null
    private var lastSpread: Float? = null // between the two fingers, in pixels
    private var zoomSpeed = 0f // zoom levels per millisecond, smoothed
    private var lastZoomMs = 0L
    private var pinchX = 0
    private var pinchY = 0

    fun onTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                spin?.cancel()
                gate.reset()
                lastAngle = null
                turning = false
                speed = 0f
                lastSpread = null
                zoomSpeed = 0f
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                lastAngle = angle(event)
                lastSpread = spread(event)
                zoomSpeed = 0f
            }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount >= 2) {
                val angle = angle(event) ?: return
                lastAngle?.let { twist(((angle - it + 540) % 360) - 180) } // the shorter way round
                lastAngle = angle
                pinch(event)
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                lastAngle = null
                if (turning) letGo()
                if (lastSpread != null) letGoOfZoom()
                lastSpread = null
            }
        }
    }

    private fun angle(event: MotionEvent): Float? {
        if (event.pointerCount < 2) return null
        val dx = (event.getX(1) - event.getX(0)).toDouble()
        val dy = (event.getY(1) - event.getY(0)).toDouble()
        return Math.toDegrees(atan2(dy, dx)).toFloat()
    }

    private fun spread(event: MotionEvent): Float? {
        if (event.pointerCount < 2) return null
        return hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))
    }

    private fun pinch(event: MotionEvent) {
        val spread = spread(event)?.takeIf { it > 0 } ?: return
        val now = SystemClock.uptimeMillis()
        lastSpread?.let {
            val levels = log2(spread / it) // what osmdroid zooms by for this move
            zoomSpeed = 0.7f * zoomSpeed + 0.3f * levels / (now - lastZoomMs).coerceIn(1, 100)
        }
        lastSpread = spread
        lastZoomMs = now
        pinchX = ((event.getX(0) + event.getX(1)) / 2).toInt()
        pinchY = ((event.getY(0) + event.getY(1)) / 2).toInt()
    }

    /** Zooms on a little where the fingers were, slowing down to a stop. */
    private fun letGoOfZoom() {
        val still = SystemClock.uptimeMillis() - lastZoomMs > STILL_MS
        if (still || abs(zoomSpeed) < MIN_ZOOM_SPEED) return
        val target = (map.zoomLevelDouble + zoomSpeed * SPIN_MS / 2).coerceIn(map.minZoomLevel, map.maxZoomLevel)
        map.controller.zoomToFixing(target, pinchX, pinchY, SPIN_MS)
        zoomSpeed = 0f
    }

    private fun twist(delta: Float) {
        val turn = gate.onTwist(delta) ?: return
        val now = SystemClock.uptimeMillis()
        if (turning) speed = 0.7f * speed + 0.3f * turn / (now - lastMs).coerceIn(1, 100)
        turning = true
        lastMs = now
        turnBy(turn)
    }

    /** Goes on at the speed of the fingers, slowing down to a stop. */
    private fun letGo() {
        turning = false
        gate.reset()
        val still = SystemClock.uptimeMillis() - lastMs > STILL_MS
        if (still || abs(speed) < MIN_SPEED) return
        // Slowing down evenly from this speed, the map turns by half of speed × time.
        val total = speed * SPIN_MS / 2
        var done = 0f
        spin = ValueAnimator.ofFloat(0f, total).apply {
            duration = SPIN_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val at = it.animatedValue as Float
                turnBy(at - done)
                done = at
            }
            start()
        }
    }

    private fun turnBy(degrees: Float) {
        map.setMapOrientation(map.mapOrientation + degrees)
        onTurned()
    }

    private companion object {
        const val SPIN_MS = 500L
        const val STILL_MS = 80L // the fingers stopped before letting go: no spin
        const val MIN_SPEED = 0.05f // degrees per millisecond
        const val MIN_ZOOM_SPEED = 0.001f // zoom levels per millisecond
    }
}
