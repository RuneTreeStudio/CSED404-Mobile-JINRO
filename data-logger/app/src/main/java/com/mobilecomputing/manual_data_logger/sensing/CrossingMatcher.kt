package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.geo.DirectedCrossing
import com.mobilecomputing.manual_data_logger.geo.angleBetween
import com.mobilecomputing.manual_data_logger.geo.directedFrom
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Works out which crossing the user is at and which way they would walk it.
 *
 * Each crossing is scored on how close its near kerb is and how well its axis fits the heading.
 * Scores are compared with each other and with "none of these", so similar crossings come out as
 * [Match.Ambiguous] rather than as a guess. The user is only asked to choose between two crossings or more: a crossing
 * that fits alone is matched, and the doubt that the user is at a crossing at all stays in its confidence, for what is
 * decided without them ([Match.sure]). A crossing only near a light on the map counts less than one known to have
 * it: around a junction, the small crossings often have none.
 */
object CrossingMatcher {

    /** @param noMatchWeight how likely it is to be none of them, on the scale of a perfect fit */
    fun match(
        fix: Fix,
        heading: Heading?,
        crossings: List<Crossing>,
        noMatchWeight: Double = SensingConfig.NO_MATCH_WEIGHT
    ): Match {
        // Accuracy is a 68% radius; dividing by 1.5 gives the spread along one axis.
        val distanceSigma = hypot(fix.accuracy / 1.5, SensingConfig.KERB_OFFSET_SIGMA_M)

        val scored = crossings.mapNotNull { crossing ->
            crossing.directedFrom(fix.latitude, fix.longitude)
                .filter { it.near.length <= SensingConfig.MATCH_RADIUS_M }
                .map { it to score(it, heading, distanceSigma) }
                .maxByOrNull { it.second }
        }.sortedByDescending { it.second }

        val total = scored.sumOf { it.second } + noMatchWeight
        val candidates = scored
            .map { (directed, score) -> Candidate(directed.crossing, directed.direction, score / total) }
            .filter { it.confidence >= SensingConfig.CANDIDATE_MIN_CONFIDENCE }
            .take(SensingConfig.MAX_CANDIDATES)

        val best = scored.firstOrNull()?.second ?: 0.0
        return when {
            best < noMatchWeight || candidates.isEmpty() -> Match.None
            // Alone, there is nothing to choose from: a question would offer one answer, and no way to say "none".
            candidates.size == 1 || candidates.first().confidence >= SensingConfig.MATCH_MIN_CONFIDENCE ->
                Match.Matched(candidates.first())
            else -> Match.Ambiguous(candidates)
        }
    }

    private fun score(directed: DirectedCrossing, heading: Heading?, distanceSigma: Double): Double {
        val distance = gaussian(directed.near.length / distanceSigma)
        val angle = heading?.let {
            gaussian(angleBetween(it.degrees, directed.axis.bearing) / it.sigma)
        } ?: 1.0
        val signal = if (directed.crossing.signal == SignalStatus.NEAR) SensingConfig.PROBABLE_SIGNAL_WEIGHT else 1.0
        return distance * angle * signal
    }

    private fun gaussian(z: Double) = exp(-z * z / 2)
}
