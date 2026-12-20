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
import kotlin.math.abs
import kotlin.math.roundToInt

private val COMPASS_POINTS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
private val COMPASS_POINTS_FR = listOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")

private fun compassPoint(bearing: Double) =
    (if (isFrench) COMPASS_POINTS_FR else COMPASS_POINTS)[(bearing / 45).roundToInt() % 8]

/** One line for the notification and the top of the tracking screen. */
fun SensingState.summary(): String = if (inVehicle) tr("In a vehicle", "En véhicule") else when (val mode = mode) {
    is Mode.Detecting -> when (mode.match) {
        is Match.Matched -> tr("At the crossing: log the light", "Au passage piéton : notez le feu")
        is Match.Ambiguous -> tr("Several possible crossings", "Plusieurs passages possibles")
        Match.None -> tr("Near a crossing", "Près d'un passage piéton")
    }
    // No distance here: the notification would be reposted on every fix.
    is Mode.Predicting -> tr("Heading to a crossing", "En route vers un passage piéton")
    // A stop where the map has no crossing with a light reads like no crossing at all.
    is Mode.Unmapped, Mode.Idle -> if (fix == null) findingPosition() else tr(
        "No crossing nearby",
        "Aucun passage à proximité"
    )
}

fun findingPosition() = tr("Finding your position…", "Recherche de la position…")

fun gpsLost() = tr("GPS signal lost", "Signal GPS perdu")

fun positionUnknown() = tr("Your position is not known yet.", "Votre position n'est pas encore connue.")

/** The line under [summary]: which light it is about, or what the user should do. */
fun SensingState.detail(lightNumbers: Map<String, Long>): String? {
    val fix = fix ?: return null
    if (inVehicle) return tr("Lights are not logged in a vehicle.", "Les feux ne sont pas relevés en véhicule.")
    return when (val mode = mode) {
        is Mode.Detecting -> when (val match = mode.match) {
            is Match.Matched -> listOfNotNull(
                lightNumbers[match.candidate.crossing.id]?.let(::lightName),
                match.candidate.label(fix)
            ).joinToString(" · ")
            is Match.Ambiguous -> tr("Which one? Tap it here or on the map.", "Lequel ? Touchez-le ici ou sur la carte.")
            Match.None -> tr("Face it with the phone flat, or tap it.", "Faites-y face, téléphone à plat, ou touchez-le.")
        }
        is Mode.Predicting -> {
            val distance = formatDistance(mode.distanceMetres)
            val eta = formatEta(mode.etaSeconds)
            tr("$distance away, in $eta · ", "À $distance, dans $eta · ") + mode.crossing.label(mode.direction, fix)
        }
        is Mode.Unmapped, Mode.Idle -> nearest?.let {
            tr("Nearest light: ", "Feu le plus proche : ") + formatDistance(it.distanceMetres)
        }
    }
}

/** The state of GPS, always shown in the pill over the map. */
fun gpsLabel(fix: Fix?, lost: Boolean): String = when {
    fix == null -> tr("Waiting for GPS", "GPS en attente")
    lost -> gpsLost()
    else -> "GPS ±${fix.accuracy.roundToInt()} m"
}

/** e.g. "Heading 45° NE", from true north. Null when no direction is known. */
fun headingLabel(degrees: Int?): String =
    degrees?.let { tr("Heading", "Cap") + " $it° ${compassPoint(it.toDouble())}" } ?: tr("Heading unknown", "Cap inconnu")

fun formatEta(seconds: Double): String {
    val total = seconds.roundToInt()
    return if (total < 60) "$total s" else "${total / 60} min ${total % 60} s"
}

fun formatDistance(metres: Double): String =
    if (metres < 1_000) "${metres.roundToInt()} m" else "%.1f km".format(uiLocale, metres / 1_000)

/** e.g. "Toward NE, 3 m to the right": enough to tell neighbouring crossings apart on the spot. */
fun Candidate.label(from: Fix): String = crossing.label(direction, from)

fun Crossing.label(direction: CrossingDirection, from: Fix): String {
    val directed = directedFrom(from.latitude, from.longitude).first { it.direction == direction }
    val axis = directed.axis
    val right = (directed.near.x * axis.y - directed.near.y * axis.x) / axis.length
    val side = when {
        abs(right) < 1.5 -> tr("straight ahead", "en face")
        right > 0 -> tr("${right.roundToInt()} m to the right", "${right.roundToInt()} m à droite")
        else -> tr("${-right.roundToInt()} m to the left", "${-right.roundToInt()} m à gauche")
    }
    return toward(axis.bearing) + ", $side"
}

private fun toward(bearing: Double) = tr("Toward", "Vers") + " ${compassPoint(bearing)}"

fun lightName(number: Long) = tr("Light\u00A0#$number", "Feu n°\u00A0$number")

/** e.g. "SW–NE" */
fun Crossing.axisLabel(): String {
    val bearing = offsetMetres(latA, lonA, latB, lonB).bearing
    return "${compassPoint(bearing + 180)}–${compassPoint(bearing)}"
}

fun Crossing.directionLabel(direction: CrossingDirection): String {
    val bearing = offsetMetres(latA, lonA, latB, lonB).bearing
    return toward(if (direction == CrossingDirection.A_TO_B) bearing else bearing + 180)
}

fun colourName(isRed: Boolean) = if (isRed) tr("Red", "Rouge") else tr("Green", "Vert")

fun LightEntry.stateLabel(): String = when {
    this is LightEntry.Inferred && turnedGreen -> "${colourName(true)} → ${colourName(false)}"
    else -> colourName(isRed)
}

fun LightEntry.sourceLabel(): String = if (this is LightEntry.Tapped) tapped() else inferred()

fun tapped() = tr("Tapped", "Saisi")

fun inferred() = tr("Inferred", "Déduit")
