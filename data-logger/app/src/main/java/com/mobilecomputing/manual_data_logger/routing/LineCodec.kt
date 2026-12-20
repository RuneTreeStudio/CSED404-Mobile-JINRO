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
