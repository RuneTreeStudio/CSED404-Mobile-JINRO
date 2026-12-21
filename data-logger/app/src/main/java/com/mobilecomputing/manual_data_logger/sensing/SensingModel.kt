package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection

/** A position. All times in this package are elapsed realtime, which never jumps. */
data class Fix(
    val elapsedMs: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float, // metres, 68% radius
    val speed: Float? = null, // m/s
    val course: Float? = null, // degrees from true north
    val courseAccuracy: Float? = null
)

enum class HeadingSource { COURSE, COMPASS, APPROACH, PHONE }

/** Where the user is going or facing, in degrees from true north. */
data class Heading(val degrees: Double, val sigma: Double, val source: HeadingSource)

enum class Motion { UNKNOWN, WAITING, WALKING, RUNNING }

val Motion.isMoving: Boolean get() = this == Motion.WALKING || this == Motion.RUNNING

data class Candidate(
    val crossing: Crossing,
    val direction: CrossingDirection,
    val confidence: Double
)

sealed interface Match {
    data object None : Match

    /** The crossing the user is at, if they are at one: [Candidate.confidence] also says how likely that is. */
    data class Matched(val candidate: Candidate) : Match

    /** Several crossings fit, always two or more, for the user to choose from. Best first. */
    data class Ambiguous(val candidates: List<Candidate>) : Match

    /** The crossing, if it is also likely that the user is at a crossing at all: what is decided without asking them. */
    val sure: Candidate?
        get() = (this as? Matched)?.candidate?.takeIf { it.confidence >= SensingConfig.MATCH_MIN_CONFIDENCE }
}

sealed interface Mode {
    data object Idle : Mode

    /** At a crossing, ready to observe its signal. */
    data class Detecting(val match: Match) : Mode

    /** On the way to [crossing]. The ETA is in a straight line at the current pace. */
    data class Predicting(
        val crossing: Crossing,
        val direction: CrossingDirection,
        val distanceMetres: Double,
        val etaSeconds: Double
    ) : Mode

    /** Stopped where the map shows no signal. [known] is set if it shows a crossing without one. */
    data class Unmapped(val known: Candidate?) : Mode
}

enum class Tier(val intervalMs: Long, val usesMotionSensors: Boolean) {
    STATIONARY(30_000, false),
    FAR(10_000, false),
    NEAR(2_000, true), // how the phone lies in a pocket is learned on the way to a crossing
    AT_CROSSING(1_000, true)
}

/** A crossing with a signal, and how far its closest point is. */
data class Nearest(val crossing: Crossing, val distanceMetres: Double)

/** A green passed on at [atMs], which can be up to 2 min after the user [crossed]. */
data class Inferred(val crossed: Crossed, val atMs: Long)

data class SensingState(
    val running: Boolean = false,
    val fix: Fix? = null,
    val heading: Heading? = null,
    val motion: Motion = Motion.UNKNOWN,
    val tier: Tier = Tier.NEAR,
    val mode: Mode = Mode.Idle,
    val nearest: Nearest? = null,
    val inferredGreens: Int = 0,
    val inVehicle: Boolean = false, // in a bus, a car or on a scooter: no light is inferred then
    val motionSinceMs: Long = 0L, // when the current motion began: the first step, or the stop
    val onCrossing: Boolean = false, // walking across the matched crossing, past its near kerb
    val lastInferred: Inferred? = null
) {
    /** The crossing an observation made now belongs to, unless several could be: then the user picks one. */
    val matched: Candidate?
        get() = ((mode as? Mode.Detecting)?.match as? Match.Matched)?.candidate
}
