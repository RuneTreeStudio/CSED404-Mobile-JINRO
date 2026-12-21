package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.routing.LightStop

/*
 * The strip of the follow card: the whole route from left to right, where the runner is on it, and each light with the
 * wait expected there at the runner's pace. Laid out here without Android types; FollowPanel draws it.
 */

/**
 * A light on the strip.
 *
 * @property x where it is, in pixels
 * @property passed already crossed: drawn faded, and without a wait
 * @property label its wait on arrival; null once passed, or when it would cover the label of a light before it
 * @property labelX the middle of [label], kept inside the strip
 * @property waits true if a wait is expected there, so that it stands out
 */
data class StripMark(val x: Float, val passed: Boolean, val label: String?, val labelX: Float, val waits: Boolean)

/** Where [metres] along a route of [routeMetres] is on a track from [start] to [end] pixels. */
fun stripX(metres: Double, routeMetres: Double, start: Float, end: Float): Float {
    val share = if (routeMetres <= 0) 0.0 else (metres / routeMetres).coerceIn(0.0, 1.0)
    return start + (share * (end - start)).toFloat()
}

/**
 * @param lights every light of the route, in order
 * @param ahead those not passed yet, with the waits to show: the last ones of [lights]
 * @param routeMetres of the whole run: the route followed and [before]
 * @param before metres run on earlier routes, before the one followed was planned: its lights are that much further
 * @param width of the whole strip, that the labels stay in
 * @param gap at least this much between two labels
 * @param measure how wide a label is, in pixels
 */
fun stripMarks(
    lights: List<LightStop>,
    ahead: List<LightStop>,
    routeMetres: Double,
    before: Double,
    start: Float,
    end: Float,
    width: Float,
    gap: Float,
    measure: (String) -> Float
): List<StripMark> {
    val passed = (lights.size - ahead.size).coerceAtLeast(0)
    var labelsEnd = Float.NEGATIVE_INFINITY // the next light comes first, and always has room
    return lights.mapIndexed { i, light ->
        val x = stripX(before + light.metres, routeMetres, start, end)
        val shown = ahead.getOrNull(i - passed)
        if (shown == null) return@mapIndexed StripMark(x, passed = true, label = null, labelX = x, waits = false)
        val text = shown.markerText()
        val half = measure(text) / 2
        val middle = if (width >= 2 * half) x.coerceIn(half, width - half) else width / 2
        val fits = middle - half >= labelsEnd + gap
        if (fits) labelsEnd = middle + half
        StripMark(x, passed = false, label = text.takeIf { fits }, labelX = middle, waits = shown.known && shown.waitSeconds >= 1)
    }
}
