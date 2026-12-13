package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.sensing.Candidate
import com.mobilecomputing.manual_data_logger.sensing.Match
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.SensingConfig
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import com.mobilecomputing.manual_data_logger.sensing.directedFrom
import com.mobilecomputing.manual_data_logger.sensing.distanceFrom

enum class HighlightRole {
    CURRENT, // the crossing the user is at or heading to
    NEAREST, // just the closest one
    TO_VALIDATE // the app needs the user's answer about it
}

/** A crossing to draw attention to. [label] is the number of its chip, or "?". */
data class Highlight(val crossing: Crossing, val role: HighlightRole, val label: String? = null)

fun SensingState.highlights(): List<Highlight> {
    val closest = listOfNotNull(nearest?.let { Highlight(it.crossing, HighlightRole.NEAREST) })
    return when (val mode = mode) {
        is Mode.Detecting -> when (val match = mode.match) {
            is Match.Matched -> listOf(Highlight(match.candidate.crossing, HighlightRole.CURRENT))
            is Match.Ambiguous -> match.candidates.mapIndexed { i, candidate ->
                Highlight(candidate.crossing, HighlightRole.TO_VALIDATE, "${i + 1}")
            }
            Match.None -> closest
        }
        is Mode.Predicting -> listOf(Highlight(mode.crossing, HighlightRole.CURRENT))
        is Mode.Unmapped -> closest + listOfNotNull(
            mode.known?.let { Highlight(it.crossing, HighlightRole.TO_VALIDATE, "?") }
        )
        Mode.Idle -> closest
    }
}

/**
 * The crossing the user means by tapping the map at a position. Not limited to the suggested ones,
 * so a tap can also correct a wrong match, but they must be standing next to it.
 */
fun SensingState.crossingTapped(
    latitude: Double,
    longitude: Double,
    toleranceMetres: Double,
    crossings: List<Crossing>
): Candidate? {
    val fix = fix ?: return null
    val match = (mode as? Mode.Detecting)?.match ?: return null
    val crossing = crossings
        .filter {
            it.hasSignal && it.distanceFrom(fix.latitude, fix.longitude) <= SensingConfig.MATCH_RADIUS_M
        }
        .map { it to it.distanceFrom(latitude, longitude) }
        .filter { it.second <= toleranceMetres }
        .minByOrNull { it.second }
        ?.first ?: return null

    val suggested = (match as? Match.Ambiguous)?.candidates?.find { it.crossing.id == crossing.id }
    return suggested ?: Candidate(
        crossing,
        crossing.directedFrom(fix.latitude, fix.longitude).minBy { it.near.length }.direction,
        confidence = 1.0
    )
}
