package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.geo.directedFrom
import com.mobilecomputing.manual_data_logger.geo.offsetMetres
import com.mobilecomputing.manual_data_logger.sensing.Candidate
import com.mobilecomputing.manual_data_logger.sensing.Fix
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.Motion
import com.mobilecomputing.manual_data_logger.sensing.SensingConfig
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import com.mobilecomputing.manual_data_logger.sensing.isMoving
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

/** How long the pill says that a green was inferred. */
const val GREEN_SHOWN_MS = 10_000L

/**
 * What the pill says the user is doing, as the phone senses it, after its [icon] if any. The time since [sinceMs], only
 * set for a wait at a light, is shown after [words]; [withDetail] is false when the detail would say something else.
 */
data class Status(
    val words: String,
    val sinceMs: Long? = null,
    val withDetail: Boolean = true,
    val icon: StatusIcon? = null
)

/** What the icon before [Status.words] shows. Drawn by the pill, so that this file needs no Android types. */
enum class StatusIcon { SEARCHING, GREEN_LIGHT, RED_LIGHT, VEHICLE, STOPPED, WALKING, RUNNING }

/**
 * The first line of the pill. Unlike [summary], it can change every second, so it is not for the notification.
 *
 * A stop is a wait at a red light where the session is at a crossing, and as long as the app would still take the green
 * that ends it for the end of a red ([SensingConfig.MAX_RED_WAIT_MS]). Only that wait is timed: any other stop is just
 * a stop.
 *
 * @param nowMs elapsed realtime, as the engine's times
 */
fun SensingState.status(nowMs: Long, numbers: Map<String, Long>): Status {
    if (fix == null) return Status(findingPosition(), icon = StatusIcon.SEARCHING)
    lastInferred?.takeIf { nowMs - it.atMs < GREEN_SHOWN_MS }?.let { green ->
        val light = numbers[green.crossed.crossing.id]?.let { " · " + lightName(it) }.orEmpty()
        return Status(tr("Green inferred", "Vert déduit") + light, withDetail = false, icon = StatusIcon.GREEN_LIGHT)
    }
    if (inVehicle) return Status(summary(), icon = StatusIcon.VEHICLE)
    val running = motion == Motion.RUNNING
    val gait = if (running) StatusIcon.RUNNING else StatusIcon.WALKING
    if (onCrossing) return Status(tr("Crossing the road", "Traversée en cours"), icon = gait)
    return when {
        motion == Motion.WAITING ->
            if (mode is Mode.Detecting && nowMs - motionSinceMs <= SensingConfig.MAX_RED_WAIT_MS) Status(
                tr("Waiting at a red light", "En attente au feu rouge"),
                sinceMs = motionSinceMs,
                icon = StatusIcon.RED_LIGHT
            )
            else Status(tr("Stopped", "À l'arrêt"), icon = StatusIcon.STOPPED)
        !motion.isMoving -> Status(summary())
        mode is Mode.Predicting -> Status(
            if (running) tr("Running to a crossing", "En courant vers un passage piéton")
            else tr("Walking to a crossing", "À pied vers un passage piéton"),
            icon = gait
        )
        mode is Mode.Detecting -> Status(
            if (running) tr("Running near a crossing", "En courant près d'un passage piéton")
            else tr("Walking near a crossing", "À pied près d'un passage piéton"),
            icon = gait
        )
        else -> Status(if (running) tr("Running", "En courant") else tr("Walking", "À pied"), icon = gait)
    }
}

/** A running time, e.g. "0:23" or "3:40". */
fun formatClock(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(uiLocale, seconds / 60, seconds % 60)
}

fun findingPosition() = tr("Finding your position…", "Recherche de la position…")

fun gpsLost() = tr("GPS signal lost", "Signal GPS perdu")

fun positionUnknown() = tr("Your position is not known yet.", "Votre position n'est pas encore connue.")

/** The line under [summary]: which light it is about, or what the user should do. Away from crossings, nothing. */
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
        is Mode.Unmapped, Mode.Idle -> null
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
