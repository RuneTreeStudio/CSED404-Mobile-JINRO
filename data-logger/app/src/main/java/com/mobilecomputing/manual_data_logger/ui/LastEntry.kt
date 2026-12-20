package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import com.mobilecomputing.manual_data_logger.geo.destination
import com.mobilecomputing.manual_data_logger.geo.directedFrom
import com.mobilecomputing.manual_data_logger.geo.distanceFrom
import com.mobilecomputing.manual_data_logger.geo.offsetMetres
import com.mobilecomputing.manual_data_logger.routing.GeoPoint
import com.mobilecomputing.manual_data_logger.sensing.Fix
import com.mobilecomputing.manual_data_logger.sensing.SensingConfig

/** How far a crossing can be from where a light was recorded to take it: positions without a recent fix can be stale. */
const val ASSIGN_RADIUS_M = 60.0
private const val MIN_CROSSING_M = 4.0
private const val MAX_CROSSING_M = 80.0

/** Where the user is with the light they just recorded: its time is kept, its crossing can still change. */
sealed interface EntryStep {
    data object Saved : EntryStep

    /** The user is to tap its crossing on the map. */
    data object Choosing : EntryStep

    /** The user places a new crossing by its ends, from kerb to kerb. */
    data class Drawing(val a: GeoPoint, val b: GeoPoint) : EntryStep
}

/**
 * @property crossing the one it was given, if any
 * @property previousSignal what was known of [crossing] before: saving a light there confirmed it, which a wrong match
 *   must not leave behind
 * @property blink counts the crossings given to it, so that the map draws attention to each new one
 * @property problem why the last tap or the new crossing was refused
 */
data class LastEntry(
    val point: TrafficLightPoint,
    val crossing: Crossing?,
    val lightNumber: Long?,
    val previousSignal: SignalStatus?,
    val step: EntryStep,
    val blink: Int = 0,
    val problem: EntryProblem? = null
)

/** Why a tap or a new crossing was refused. Worded only when shown, in the language of the moment. */
enum class EntryProblem {
    TOO_FAR, TOO_SHORT, TOO_LONG;

    fun text(): String = when (this) {
        TOO_FAR -> tr(
            "This crossing is more than ${ASSIGN_RADIUS_M.toInt()} m from you.",
            "Ce passage est à plus de ${ASSIGN_RADIUS_M.toInt()} m de vous."
        )
        TOO_SHORT -> tr(
            "This crossing is too short: put one end on each pavement.",
            "Ce passage est trop court : placez un bout sur chaque trottoir."
        )
        TOO_LONG -> tr(
            "This crossing is too long: put one end on each pavement.",
            "Ce passage est trop long : placez un bout sur chaque trottoir."
        )
    }
}

sealed interface EntryTap {
    data class Found(val crossing: Crossing) : EntryTap
    data object TooFar : EntryTap
    data object Nothing : EntryTap
}

/** The crossing the user means by tapping the map, with or without a known signal: they saw the light. */
fun entryTapAt(
    latitude: Double,
    longitude: Double,
    toleranceMetres: Double,
    fix: Fix?,
    crossings: List<Crossing>
): EntryTap {
    val tapped = crossings
        .map { it to it.distanceFrom(latitude, longitude) }
        .filter { it.second <= toleranceMetres }
        .minByOrNull { it.second }
        ?.first ?: return EntryTap.Nothing
    val far = fix != null && tapped.distanceFrom(fix.latitude, fix.longitude) > ASSIGN_RADIUS_M
    return if (far) EntryTap.TooFar else EntryTap.Found(tapped)
}

/** A first guess for a new crossing: from where the user stands, straight ahead, as long as most crossings. */
fun draftCrossing(latitude: Double, longitude: Double, headingDegrees: Double): EntryStep.Drawing {
    val (lat, lon) = destination(latitude, longitude, headingDegrees, SensingConfig.USER_CROSSING_LENGTH_M)
    return EntryStep.Drawing(GeoPoint(latitude, longitude), GeoPoint(lat, lon))
}

/** Null if the crossing can be kept, otherwise why not. */
fun EntryStep.Drawing.problem(): EntryProblem? {
    val metres = offsetMetres(a.lat, a.lon, b.lat, b.lon).length
    return when {
        metres < MIN_CROSSING_M -> EntryProblem.TOO_SHORT
        metres > MAX_CROSSING_M -> EntryProblem.TOO_LONG
        else -> null
    }
}

fun LastEntry.title(): String {
    val recorded = colourName(point.isRed) + tr(" recorded", " enregistré")
    return when (step) {
        is EntryStep.Drawing -> tr("New crossing", "Nouveau passage")
        EntryStep.Choosing -> if (crossing == null) recorded + tr(", no crossing", ", sans passage")
        else tr("Which crossing?", "Quel passage ?")
        EntryStep.Saved -> listOfNotNull(recorded, lightNumber?.let(::lightName)).joinToString(" · ")
    }
}

/** The line under [title]: what to check, or what to do. */
fun LastEntry.detail(fix: Fix?): String = problem?.text() ?: when (step) {
    is EntryStep.Drawing -> tr(
        "Drag its two ends, from one pavement to the other.",
        "Glissez ses deux bouts, d'un trottoir à l'autre."
    )
    EntryStep.Choosing -> tr(
        "Tap its crossing on the map, ${ASSIGN_RADIUS_M.toInt()} m away at most.",
        "Touchez son passage sur la carte, à ${ASSIGN_RADIUS_M.toInt()} m au plus."
    )
    EntryStep.Saved -> {
        val where = crossing?.let { c ->
            fix?.let { c.label(c.directedFrom(it.latitude, it.longitude).minBy { d -> d.near.length }.direction, it) }
        }
        listOfNotNull(where, tr("Check the blinking crossing.", "Vérifiez le passage qui clignote.")).joinToString(" · ")
    }
}
