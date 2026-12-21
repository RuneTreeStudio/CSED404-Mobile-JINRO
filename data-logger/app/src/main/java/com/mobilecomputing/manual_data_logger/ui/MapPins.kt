package com.mobilecomputing.manual_data_logger.ui

import kotlin.math.hypot
import kotlin.math.ln

/*
 * How the lights of a route are drawn while it is followed, without Android types: pins standing on the map, as big as
 * the zoom allows, so that zoomed out the screen is not covered with them.
 */

/** How much of a pin is drawn. */
enum class PinDetail {
    DOT, // the small dot of any light
    COMPACT, // a pin with a figure, standing or walking
    FULL // a pin with a signal head of two lamps, and the countdown
}

private const val COMPACT_ZOOM = 15.5 // further out, the pins of a route would hide the streets
private const val FULL_ZOOM = 17.0 // further out, the lamps and the countdown are too small to read

/**
 * @param depth how big things look at the light, 1 near the runner, less further away on a tilted map: a light seen half
 * as big is drawn as if the map was one zoom level further out.
 */
fun pinDetail(zoom: Double, depth: Float): PinDetail {
    val seen = zoom + ln(depth.toDouble()) / ln(2.0)
    return when {
        seen < COMPACT_ZOOM -> PinDetail.DOT
        seen < FULL_ZOOM -> PinDetail.COMPACT
        else -> PinDetail.FULL
    }
}

/** The round head of a pin on the screen. */
data class PinHead(val x: Float, val y: Float, val radius: Float)

/**
 * Which pins keep their head, in the order of the route: one whose head would cover more than half of another already
 * kept stays a dot. The next light keeps its own, and two lights of one junction do not hide each other.
 */
fun keptPins(heads: List<PinHead>): List<Boolean> {
    val kept = mutableListOf<PinHead>()
    return heads.map { head ->
        val free = kept.none { hypot(it.x - head.x, it.y - head.y) < (it.radius + head.radius) / 2 }
        if (free) kept += head
        free
    }
}
