package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.geo.directedFrom
import com.mobilecomputing.manual_data_logger.geo.offsetMetres
import com.mobilecomputing.manual_data_logger.sensing.Candidate
import com.mobilecomputing.manual_data_logger.sensing.Fix
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val COMPASS_POINTS = listOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")

private fun compassPoint(bearing: Double) = COMPASS_POINTS[(bearing / 45).roundToInt() % 8]

/** One line for the notification and the top of the tracking screen. */
fun SensingState.summary(): String = if (inVehicle) "En véhicule" else when (val mode = mode) {
    is Mode.Detecting -> when (mode.match) {
        is Match.Matched -> "Au passage piéton : notez le feu"
        is Match.Ambiguous -> "Plusieurs passages possibles"
        Match.None -> "Près d'un passage piéton"
    }
    // No distance here: the notification would be reposted on every fix.
    is Mode.Predicting -> "En route vers un passage piéton"
    // A stop where the map has no crossing with a light reads like no crossing at all.
    is Mode.Unmapped, Mode.Idle -> if (fix == null) "Recherche de la position…" else "Aucun passage à proximité"
}

/** The line under [summary]: which light it is about, or what the user should do. */
fun SensingState.detail(lightNumbers: Map<String, Long>): String? {
    val fix = fix ?: return null
    if (inVehicle) return "Les feux ne sont pas relevés en véhicule."
    return when (val mode = mode) {
        is Mode.Detecting -> when (val match = mode.match) {
            is Match.Matched -> listOfNotNull(
                lightNumbers[match.candidate.crossing.id]?.let(::lightName),
                match.candidate.label(fix)
            ).joinToString(" · ")
            is Match.Ambiguous -> "Lequel ? Touchez-le ici ou sur la carte."
            Match.None -> "Faites-y face, téléphone à plat, ou touchez-le."
        }
        is Mode.Predicting ->
            "À ${formatDistance(mode.distanceMetres)}, dans ${formatEta(mode.etaSeconds)} · " +
                mode.crossing.label(mode.direction, fix)
        is Mode.Unmapped, Mode.Idle -> nearest?.let { "Feu le plus proche : ${formatDistance(it.distanceMetres)}" }
    }
}

/** The state of GPS, always shown in the pill over the map. */
fun gpsLabel(fix: Fix?, lost: Boolean): String = when {
    fix == null -> "GPS en attente"
    lost -> "Signal GPS perdu"
    else -> "GPS ±${fix.accuracy.roundToInt()} m"
}

/** e.g. "Cap 45° NE", from true north. Null when no direction is known. */
fun headingLabel(degrees: Int?): String =
    degrees?.let { "Cap $it° ${compassPoint(it.toDouble())}" } ?: "Cap inconnu"

fun formatEta(seconds: Double): String {
    val total = seconds.roundToInt()
    return if (total < 60) "$total s" else "${total / 60} min ${total % 60} s"
}

fun formatDistance(metres: Double): String =
    if (metres < 1_000) "${metres.roundToInt()} m" else "%.1f km".format(Locale.FRANCE, metres / 1_000)

/** e.g. "Vers NE, 3 m à droite": enough to tell neighbouring crossings apart on the spot. */
fun Candidate.label(from: Fix): String = crossing.label(direction, from)

fun Crossing.label(direction: CrossingDirection, from: Fix): String {
    val directed = directedFrom(from.latitude, from.longitude).first { it.direction == direction }
    val axis = directed.axis
    val right = (directed.near.x * axis.y - directed.near.y * axis.x) / axis.length
    val side = when {
        abs(right) < 1.5 -> "en face"
        right > 0 -> "${right.roundToInt()} m à droite"
        else -> "${-right.roundToInt()} m à gauche"
    }
    return "Vers ${compassPoint(axis.bearing)}, $side"
}

fun lightName(number: Long) = "Feu n°\u00A0$number"

/** e.g. "SO–NE" */
fun Crossing.axisLabel(): String {
    val bearing = offsetMetres(latA, lonA, latB, lonB).bearing
    return "${compassPoint(bearing + 180)}–${compassPoint(bearing)}"
}

fun Crossing.directionLabel(direction: CrossingDirection): String {
    val bearing = offsetMetres(latA, lonA, latB, lonB).bearing
    return "Vers ${compassPoint(if (direction == CrossingDirection.A_TO_B) bearing else bearing + 180)}"
}

fun LightEntry.stateLabel(): String = when {
    this is LightEntry.Inferred && turnedGreen -> "Rouge → Vert"
    isRed -> "Rouge"
    else -> "Vert"
}

fun LightEntry.sourceLabel(): String = if (this is LightEntry.Tapped) "Saisi" else "Déduit"
