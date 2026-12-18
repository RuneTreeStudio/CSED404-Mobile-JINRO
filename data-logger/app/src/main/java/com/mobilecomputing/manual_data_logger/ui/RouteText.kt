package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.routing.LightStop
import com.mobilecomputing.manual_data_logger.routing.Route
import kotlin.math.roundToInt

/** e.g. "4,2 km · 25 min, dont 1 min 10 s d'attente" */
fun Route.summary(): String =
    "${formatDistance(metres)} · ${minutes(seconds)}, " +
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

/** The next light, or what happened to the route. */
fun RouteState.progressTitle(): String? {
    val progress = progress ?: return null
    val light = progress.ahead.lights.firstOrNull()
    return when {
        progress.hasArrived -> "Parcours terminé"
        progress.isOff -> "Hors du parcours, nouveau calcul…"
        light == null -> "Plus de feu sur le parcours"
        else -> "Feu dans ${formatDistance(light.metres - progress.metres)} · ${light.waitText()}"
    }
}

/** The line under [progressTitle]. */
fun RouteState.progressDetail(): String? {
    val progress = progress?.takeIf { !it.hasArrived } ?: return null
    val left = "Reste ${formatDistance(progress.ahead.metres)}, environ ${minutes(progress.ahead.seconds)}"
    val pace = progress.pace?.let { "allure ${formatPace((1000 / it).roundToInt())}" }
    return listOfNotNull("Parcours recalculé".takeIf { replanned }, left, pace).joinToString(" · ")
}

/** Never "go": this is an estimate, and the runner has to look at the light. */
private fun LightStop.waitText(): String = when {
    !known -> "cycle inconnu"
    waitSeconds < 1 -> "pas d'attente prévue"
    else -> "attente prévue ${formatEta(waitSeconds)}"
}

private fun minutes(seconds: Double) = "${(seconds / 60).roundToInt().coerceAtLeast(1)} min"

/** On the map. An average must not look like a forecast. */
fun LightStop.markerText(): String = if (known) "${waitSeconds.roundToInt()} s" else "?"

/** e.g. "6:15 /km" */
fun formatPace(secondsPerKm: Int): String = "${secondsPerKm / 60}:${"${secondsPerKm % 60}".padStart(2, '0')} /km"
