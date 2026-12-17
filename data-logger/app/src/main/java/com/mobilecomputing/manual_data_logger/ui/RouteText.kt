package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.routing.LightStop
import com.mobilecomputing.manual_data_logger.routing.Route
import kotlin.math.roundToInt

/** e.g. "4,2 km · 25 min, dont 1 min 10 s d'attente" */
fun Route.summary(): String =
    "${formatDistance(metres)} · ${(seconds / 60).roundToInt().coerceAtLeast(1)} min, " +
        if (waitSeconds < 1) "sans attente" else "dont ${formatEta(waitSeconds)} d'attente"

/** The line under [summary]: how much of the wait is really foreseen. */
fun Route.lightsDetail(): String {
    val unknown = lights.count { !it.known }
    val count = if (lights.size == 1) "1 feu" else "${lights.size} feux"
    return when (unknown) {
        0 -> if (lights.isEmpty()) "Aucun feu sur le parcours" else "$count de cycle connu"
        lights.size -> "$count de cycle inconnu : attente moyenne comptée"
        else -> "$count, dont $unknown de cycle inconnu : attente moyenne comptée"
    }
}

/** On the map. An average must not look like a forecast. */
fun LightStop.markerText(): String = if (known) "${waitSeconds.roundToInt()} s" else "?"

/** e.g. "6:15 /km" */
fun formatPace(secondsPerKm: Int): String = "${secondsPerKm / 60}:${"${secondsPerKm % 60}".padStart(2, '0')} /km"
