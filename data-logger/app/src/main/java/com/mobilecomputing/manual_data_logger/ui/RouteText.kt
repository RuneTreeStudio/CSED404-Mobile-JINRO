package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.routing.LightStop
import com.mobilecomputing.manual_data_logger.routing.Route
import kotlin.math.ceil
import kotlin.math.roundToInt

/** e.g. "4.2 km · 25 min, including 1 min 10 s of waiting" */
fun Route.summary(): String {
    val wait = formatEta(waitSeconds)
    return "${formatDistance(metres)} · ${minutes(seconds)}, " +
        if (waitSeconds < 1) tr("no waiting", "sans attente") else tr("including $wait of waiting", "dont $wait d'attente")
}

/** The line under [summary]: how much of the wait is really foreseen. */
fun Route.lightsDetail(): String {
    val unknown = lights.count { !it.known }
    val count = lightCount(lights.size)
    val average = tr("average wait counted", "attente moyenne comptée")
    return when (unknown) {
        0 -> if (lights.isEmpty()) tr("No lights on the route", "Aucun feu sur le parcours")
        else tr("$count with a known cycle", "$count de cycle connu")
        lights.size -> tr("$count with an unknown cycle: $average", "$count de cycle inconnu : $average")
        else -> tr("$count, $unknown with an unknown cycle: $average", "$count, dont $unknown de cycle inconnu : $average")
    }
}

/**
 * After "Start", until the runner sets off: the moment the route was planned for. Leaving a few seconds early or late,
 * it is planned again.
 */
fun RouteState.countdownTitle(nowMs: Long): String? {
    if (!running || departed || route == null) return null
    val seconds = ceil((departureMs - nowMs) / 1000.0).toInt()
    return if (seconds >= 1) tr("Leave in $seconds s", "Départ dans $seconds s") else tr("Time to leave", "C'est le moment de partir")
}

/** The next light, or what happened to the route. */
fun RouteState.progressTitle(): String? {
    val progress = progress ?: return null
    val light = progress.ahead.lights.firstOrNull()
    return when {
        progress.hasArrived -> tr("Route finished", "Parcours terminé")
        progress.isOff -> if (habit != null) tr("Off your usual route", "Hors du parcours habituel")
        else tr("Off the route, replanning…", "Hors du parcours, nouveau calcul…")
        light == null -> tr("No more lights on the route", "Plus de feu sur le parcours")
        else -> tr("Light in ", "Feu dans ") + "${formatDistance(light.metres - progress.metres)} · ${light.waitText()}"
    }
}

/** The line under [progressTitle]. */
fun RouteState.progressDetail(): String? {
    val progress = progress?.takeIf { !it.hasArrived } ?: return null
    val metres = formatDistance(progress.ahead.metres)
    val time = minutes(progress.ahead.seconds)
    val left = tr("$metres left, about $time", "Reste $metres, environ $time")
    val pace = progress.pace?.let { tr("pace", "allure") + " ${formatPace((1000 / it).roundToInt())}" }
    return listOfNotNull(tr("Route replanned", "Parcours recalculé").takeIf { replanned }, left, pace).joinToString(" · ")
}

/**
 * The title of the banner over the map while a route is followed in its tab, like the instruction of a navigation app:
 * the countdown to leave, then the next light, or what happened to the route. Null while there is nothing to follow yet.
 */
fun RouteState.bannerTitle(nowMs: Long): String? {
    if (paused) return pausedLabel()
    countdownTitle(nowMs)?.let { return it }
    val progress = progress ?: return null
    val light = progress.ahead.lights.firstOrNull()
    return when {
        progress.hasArrived || progress.isOff || light == null -> progressTitle()
        else -> tr("Light in ", "Feu dans ") + formatDistance(light.metres - progress.metres)
    }
}

/** The line under [bannerTitle]: what to expect at the next light, or before leaving, where it is. */
fun RouteState.bannerDetail(nowMs: Long): String? {
    if (paused) return tr("Resume to time the lights again", "Reprenez pour recalculer les attentes aux feux")
    val progress = progress?.takeIf { !it.hasArrived && !it.isOff } ?: return null
    if (countdownTitle(nowMs) != null) return progressTitle()
    val wait = progress.ahead.lights.firstOrNull()?.waitText()
    if (replanned) return listOfNotNull(tr("Route replanned", "Parcours recalculé"), wait).joinToString(" · ")
    return wait?.replaceFirstChar { it.uppercase(uiLocale) }
}

/** e.g. "arrive 18:42", beside the minutes left. */
fun arrivalText(clock: String): String = tr("arrive $clock", "arrivée $clock")

/** e.g. "8 min", at least 1 until the end. */
fun minutesLeft(seconds: Double): String = minutes(seconds)

/** What the strip of the follow card shows, for a screen reader. */
fun stripDescription(ahead: List<LightStop>): String =
    if (ahead.isEmpty()) tr("No more lights on the route", "Plus de feu sur le parcours")
    else tr("Expected waits at the lights ahead: ", "Attentes prévues aux prochains feux : ") +
        ahead.joinToString(", ") { it.markerText() }

fun pausedLabel() = tr("Paused", "En pause")

fun pauseLabel() = tr("Pause", "Pause")

/** Never "go": this is an estimate, and the runner has to look at the light. */
private fun LightStop.waitText(): String = when {
    !known -> tr("unknown cycle", "cycle inconnu")
    waitSeconds < 1 -> tr("no wait expected", "pas d'attente prévue")
    else -> tr("expected wait", "attente prévue") + " ${formatEta(waitSeconds)}"
}

private fun minutes(seconds: Double) = "${(seconds / 60).roundToInt().coerceAtLeast(1)} min"

fun RouteProblem.text(): String = when (this) {
    RouteProblem.NO_POSITION -> positionUnknown()
    RouteProblem.OFF_THE_MAP ->
        tr(
            "You, or one of the points, are too far from known streets.",
            "Un des points, ou vous, êtes trop loin des rues connues."
        )
    RouteProblem.NO_WAY -> tr("No path found to this point.", "Aucun chemin trouvé jusqu'à ce point.")
}

/** On the map. An average must not look like a forecast. */
fun LightStop.markerText(): String = if (known) "${waitSeconds.roundToInt()} s" else "?"

/** e.g. "6:15 /km" */
fun formatPace(secondsPerKm: Int): String = "${secondsPerKm / 60}:${"${secondsPerKm % 60}".padStart(2, '0')} /km"
