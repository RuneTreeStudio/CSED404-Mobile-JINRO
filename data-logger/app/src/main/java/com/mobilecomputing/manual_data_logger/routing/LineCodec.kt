package com.mobilecomputing.manual_data_logger.routing

import java.util.Locale

/** A line as text, "lat,lon;lat,lon", to the tenth of a metre. */
object LineCodec {
    fun encode(line: List<GeoPoint>): String =
        line.joinToString(";") { String.format(Locale.ROOT, "%.6f,%.6f", it.lat, it.lon) }

    fun decode(text: String): List<GeoPoint> =
        if (text.isEmpty()) emptyList()
        else text.split(';').map { pair ->
            val (lat, lon) = pair.split(',')
            GeoPoint(lat.toDouble(), lon.toDouble())
        }
}

/** The lights of a route as text, "metres id;metres id", in order along its line. */
object LightsCodec {
    fun encode(lights: List<LightStop>): String =
        lights.joinToString(";") { String.format(Locale.ROOT, "%.1f %s", it.metres, it.lightId) }

    /** Their waits are not kept: they are foreseen again for each run. */
    fun decode(text: String): List<LightStop> =
        if (text.isEmpty()) emptyList()
        else text.split(';').map { entry ->
            val (metres, id) = entry.split(' ', limit = 2)
            LightStop(id, -1, metres.toDouble(), 0.0, known = false)
        }
}

/**
 * A run in time as text. Its positions are "tenths of a second,lat,lon,speed;…", the speed in metres per second to the
 * hundredth, or empty when GPS did not say; the cuts of the pauses are "ms;ms", and the waits to leave "from-to;from-to".
 */
object TraceCodec {
    fun encode(samples: List<TraceSample>): String =
        samples.joinToString(";") {
            val speed = it.speed?.let { s -> String.format(Locale.ROOT, "%.2f", s) }.orEmpty()
            String.format(Locale.ROOT, "%d,%.6f,%.6f,%s", it.ms / 100, it.place.lat, it.place.lon, speed)
        }

    fun decode(text: String): List<TraceSample> =
        if (text.isEmpty()) emptyList()
        else text.split(';').map { entry ->
            val (tenths, lat, lon, speed) = entry.split(',')
            TraceSample(tenths.toLong() * 100, GeoPoint(lat.toDouble(), lon.toDouble()), speed.toDoubleOrNull())
        }

    fun encodeCuts(cuts: List<Long>): String = cuts.joinToString(";")

    fun decodeCuts(text: String): List<Long> = if (text.isEmpty()) emptyList() else text.split(';').map(String::toLong)

    fun encodeSpans(spans: List<LongRange>): String = spans.joinToString(";") { "${it.first}-${it.last}" }

    fun decodeSpans(text: String): List<LongRange> =
        if (text.isEmpty()) emptyList()
        else text.split(';').map { span ->
            val (from, to) = span.split('-')
            from.toLong()..to.toLong()
        }
}
