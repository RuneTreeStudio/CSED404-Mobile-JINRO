package com.mobilecomputing.manual_data_logger.routing

/*
 * The pace of a run in time and where it stopped, from its trace, for the chart of its panel. A stop at a light is what
 * planning the route and the moment to leave try to spare the runner, so stops are told apart by what they were.
 * Everything is found again each time the run is shown, as the crossings change: nothing of it is stored.
 */

/** What a stop of a run was. */
enum class StopKind {
    /** Waiting for the best moment to leave, as the app advised: at the start, or after a pause. */
    START,

    /** At a light. */
    LIGHT,
    OTHER
}

/** A stop of a run, in ms since its start, pauses left out. */
data class RunStop(val fromMs: Long, val toMs: Long, val kind: StopKind) {
    val ms: Long get() = toMs - fromMs
}

/** The speed of the runner at one moment, smoothed, in metres per second. */
data class PacePoint(val ms: Long, val speed: Double)

/**
 * @property stretches the speed in time, one list per stretch without a pause or a gap of GPS
 * @property stops in order
 */
class RunPace(val trace: RunTrace, val stretches: List<List<PacePoint>>, val stops: List<RunStop>) {
    val atLightsMs: Long get() = stops.filter { it.kind == StopKind.LIGHT }.sumOf { it.ms }
    val lightStops: Int get() = stops.count { it.kind == StopKind.LIGHT }
    val otherStopsMs: Long get() = stops.filter { it.kind == StopKind.OTHER }.sumOf { it.ms }

    /** The whole countdowns, whether the runner stood still or not. */
    val waitingToLeaveMs: Long get() = trace.startWaits.sumOf { it.last - it.first }
}

/**
 * The speed is the one GPS measured, or else the way covered over [RoutingConfig.PACE_SMOOTH_MS] on either side: from
 * one second to the next, GPS wandering around a runner who waits would look like running. Then it is the median over
 * as long on either side: a single wrong value is left out, and the edges of a stop stay sharp.
 * A stop is a time slower than [RoutingConfig.MIN_MOVING_SPEED] for at least [RoutingConfig.MIN_STOP_MS]. One
 * within [RoutingConfig.STARTUP_LIGHT_M] of a crossing with a light is at that light.
 *
 * @param lights the crossings with a light
 */
fun RunTrace.pace(lights: List<LightLine>): RunPace {
    val stretches = stretches()
    val speeds = stretches.map { smoothed(it, rawSpeeds(it)) }
    val stops = stretches.zip(speeds).flatMap { (samples, points) -> stopsIn(samples, points, lights) }
    return RunPace(this, speeds, stops)
}

/** The samples, split where a pause was cut out or GPS gave nothing for a while: nothing is known of what happened. */
private fun RunTrace.stretches(): List<List<TraceSample>> {
    val result = mutableListOf<MutableList<TraceSample>>()
    for (sample in samples) {
        val last = result.lastOrNull()?.last()
        val broken = last == null || sample.ms - last.ms > RoutingConfig.PACE_GAP_MS ||
            cuts.any { it >= last.ms && it <= sample.ms }
        if (broken) result += mutableListOf(sample) else result.last() += sample
    }
    return result
}

private fun rawSpeeds(samples: List<TraceSample>): List<Double> {
    val windows = windows(samples)
    return samples.indices.map { i ->
        samples[i].speed ?: windows[i].let { speedBetween(samples[it.first], samples[it.last]) }
    }
}

/** The samples within [RoutingConfig.PACE_SMOOTH_MS] of each one, as ranges of indices. */
private fun windows(samples: List<TraceSample>): List<IntRange> {
    var from = 0
    var to = 0
    return samples.map { sample ->
        while (samples[from].ms < sample.ms - RoutingConfig.PACE_SMOOTH_MS) from++
        while (to + 1 < samples.size && samples[to + 1].ms <= sample.ms + RoutingConfig.PACE_SMOOTH_MS) to++
        from..to
    }
}

private fun speedBetween(a: TraceSample, b: TraceSample): Double {
    val seconds = (b.ms - a.ms) / 1000.0
    return if (seconds <= 0) 0.0 else metresBetween(a.place, b.place) / seconds
}

private fun smoothed(samples: List<TraceSample>, raw: List<Double>): List<PacePoint> =
    samples.zip(windows(samples)) { sample, window ->
        PacePoint(sample.ms, median(raw.subList(window.first, window.last + 1)))
    }

private fun median(values: List<Double>): Double {
    val sorted = values.sorted()
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
}

/** Each stop lasts from halfway after the last moving moment to halfway before the next one. */
private fun RunTrace.stopsIn(samples: List<TraceSample>, points: List<PacePoint>, lights: List<LightLine>): List<RunStop> {
    val stops = mutableListOf<RunStop>()
    var i = 0
    while (i < points.size) {
        if (points[i].speed >= RoutingConfig.MIN_MOVING_SPEED) {
            i++
            continue
        }
        var j = i
        while (j + 1 < points.size && points[j + 1].speed < RoutingConfig.MIN_MOVING_SPEED) j++
        val fromMs = if (i > 0) (points[i - 1].ms + points[i].ms) / 2 else points[i].ms
        val toMs = if (j + 1 < points.size) (points[j].ms + points[j + 1].ms) / 2 else points[j].ms
        if (toMs - fromMs >= RoutingConfig.MIN_STOP_MS) {
            stops += RunStop(fromMs, toMs, kindOf(fromMs, toMs, samples.subList(i, j + 1), lights))
        }
        i = j + 1
    }
    return stops
}

private fun RunTrace.kindOf(fromMs: Long, toMs: Long, samples: List<TraceSample>, lights: List<LightLine>): StopKind {
    val middle = (fromMs + toMs) / 2
    if (startWaits.any { middle in it }) return StopKind.START
    // Where the runner stood: the median of the positions, which GPS wandering around them does not pull.
    val place = GeoPoint(median(samples.map { it.place.lat }), median(samples.map { it.place.lon }))
    val atLight = lights.any { light ->
        listOf(light.a, light.b).closestTo(place).first().distance <= RoutingConfig.STARTUP_LIGHT_M
    }
    return if (atLight) StopKind.LIGHT else StopKind.OTHER
}
