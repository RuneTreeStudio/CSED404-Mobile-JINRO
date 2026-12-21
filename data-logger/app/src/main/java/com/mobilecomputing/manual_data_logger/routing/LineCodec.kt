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
