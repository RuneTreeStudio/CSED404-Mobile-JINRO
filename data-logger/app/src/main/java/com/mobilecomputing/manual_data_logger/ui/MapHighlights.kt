package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.geo.directedFrom
import com.mobilecomputing.manual_data_logger.geo.distanceFrom
import com.mobilecomputing.manual_data_logger.sensing.Candidate
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.SensingConfig
import com.mobilecomputing.manual_data_logger.sensing.SensingState

enum class HighlightRole {
    CURRENT, // the crossing the user is at or heading to
    NEAREST, // just the closest one
    TO_VALIDATE // the app needs the user's answer about it
}

/** A crossing to draw attention to. [label] is the number of its chip, or "?". */
data class Highlight(val crossing: Crossing, val role: HighlightRole, val label: String? = null)

/** @param asked the crossing without a signal that the user tapped, if any */
fun SensingState.highlights(asked: Crossing? = null): List<Highlight> {
    val closest = listOfNotNull(nearest?.let { Highlight(it.crossing, HighlightRole.NEAREST) })
    val unsure = asked ?: (mode as? Mode.Unmapped)?.known?.crossing
    val highlights = when (val mode = mode) {
        is Mode.Detecting -> when (val match = mode.match) {
            is Match.Matched -> listOf(Highlight(match.candidate.crossing, HighlightRole.CURRENT))
            is Match.Ambiguous -> match.candidates.mapIndexed { i, candidate ->
                Highlight(candidate.crossing, HighlightRole.TO_VALIDATE, "${i + 1}")
            }
            Match.None -> closest
        }
        is Mode.Predicting -> listOf(Highlight(mode.crossing, HighlightRole.CURRENT))
        is Mode.Unmapped, Mode.Idle -> closest
    }
    return highlights + listOfNotNull(unsure?.let { Highlight(it, HighlightRole.TO_VALIDATE, "?") })
}

sealed interface MapTap {
    /** The user is at this crossing. */
    data class Pick(val candidate: Candidate) : MapTap

    /** Not known to have a signal: ask before adding one, since a tap can be a slip. */
    data class Ask(val crossing: Crossing) : MapTap

    /** Tapped again once it is the one the session is about: the user wants to see its light. */
    data class Open(val crossing: Crossing) : MapTap
}

/** Whether the user is close enough to [crossing] to say something about it. */
fun SensingState.isWithinReach(crossing: Crossing): Boolean =
    fix?.let { crossing.distanceFrom(it.latitude, it.longitude) <= SensingConfig.MATCH_RADIUS_M } ?: false

/**
 * What the user means by tapping the map at a position. Not limited to the suggested crossings,
 * so a tap can also correct a wrong match, but they must be standing next to the crossing. A tap on the crossing
 * already matched opens its light.
 */
fun SensingState.tapAt(
    latitude: Double,
    longitude: Double,
    toleranceMetres: Double,
    crossings: List<Crossing>
): MapTap? {
    val fix = fix ?: return null
    val crossing = crossings
        .filter { isWithinReach(it) }
        .map { it to it.distanceFrom(latitude, longitude) }
        .filter { it.second <= toleranceMetres }
        .minByOrNull { it.second }
        ?.first ?: return null
    if (!crossing.hasSignal) return MapTap.Ask(crossing)
    if (crossing.id == matched?.crossing?.id) return MapTap.Open(crossing)

    val match = (mode as? Mode.Detecting)?.match ?: return null
    val suggested = (match as? Match.Ambiguous)?.candidates?.find { it.crossing.id == crossing.id }
    return MapTap.Pick(
        suggested ?: Candidate(
            crossing,
            crossing.directedFrom(fix.latitude, fix.longitude).minBy { it.near.length }.direction,
            confidence = 1.0
        )
    )
}
