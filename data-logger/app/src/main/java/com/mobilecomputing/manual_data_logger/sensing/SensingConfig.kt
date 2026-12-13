package com.mobilecomputing.manual_data_logger.sensing

/** Starting values. Tune them from recorded walks, see [SessionRecorder]. */
object SensingConfig {
    // Fences, in metres to the nearest crossing with a signal. Exits are wider to avoid flapping.
    const val AT_CROSSING_ENTER_M = 30.0
    const val AT_CROSSING_EXIT_M = 45.0
    const val NEAR_ENTER_M = 150.0
    const val NEAR_EXIT_M = 200.0
    const val STATIONARY_AFTER_MS = 120_000L
    const val AT_CROSSING_TIMEOUT_MS = 300_000L // longer than any red light: not waiting to cross
    const val STATIONARY_EXIT_M = 30.0
    const val WATCHED_INTERVAL_MS = 1_000L // GPS rate while the user looks at the live map
    const val FIX_MAX_AGE_MS = 5_000L // older fixes are not tied to an observation

    // Matching
    const val MATCH_RADIUS_M = 30.0
    const val KERB_OFFSET_SIGMA_M = 3.0 // standing back from the kerb, plus map error
    const val COURSE_SIGMA_DEG = 20.0
    const val COMPASS_SIGMA_DEG = 25.0
    const val APPROACH_SIGMA_DEG = 60.0
    const val NO_MATCH_WEIGHT = 0.05 // likelihood given to "none of these crossings"
    const val MATCH_MIN_CONFIDENCE = 0.75
    const val CANDIDATE_MIN_CONFIDENCE = 0.1
    const val MAX_CANDIDATES = 3

    // Heading
    const val COURSE_MIN_SPEED = 0.8 // m/s; GPS course is noise below this
    const val COURSE_MAX_ERROR_DEG = 45f
    const val COMPASS_MAX_TILT_DEG = 65f // beyond this the phone is upright and azimuth is unreliable
    const val COMPASS_MAX_AGE_MS = 2_000L
    const val APPROACH_MAX_AGE_MS = 180_000L

    // Motion
    const val ACCEL_WINDOW_MS = 2_000L
    const val ACCEL_MIN_SAMPLES = 15
    const val STILL_ACCEL_STD = 0.6 // m/s²
    const val MOVING_ACCEL_STD = 1.2
    const val STILL_SPEED = 0.4 // m/s
    const val MOVING_SPEED = 0.7
    const val CERTAIN_MOVING_SPEED = 1.5
    const val RUNNING_SPEED = 2.2
    const val SPEED_MAX_AGE_MS = 15_000L
    const val MOTION_HOLD_MS = 1_000L

    // Prediction
    const val PREDICTION_RANGE_M = 300.0
    const val PREDICTION_CONE_DEG = 45.0
    const val SPEED_SMOOTHING = 0.3

    // Crossings missing from the map
    const val UNMAPPED_AFTER_MS = 8_000L
    const val USER_CROSSING_LENGTH_M = 14.0 // median length of the mapped crossings

    // Inferred greens
    const val MIN_WAIT_MS = 5_000L
    const val WAIT_RADIUS_M = 10.0
    const val CROSSED_FRACTION = 0.75 // people cut the corner before the far kerb
    const val MAX_TRACK_ERROR_DEG = 25.0
    const val MAX_FIX_ERROR_M = 20f
    const val MIN_CROSSING_SPEED = 0.6
    const val CROSSING_GRACE_MS = 10_000L
    const val MAX_PEDESTRIAN_SPEED = 6.0
    const val MAX_RED_WAIT_MS = 120_000L // longer than any red light: not waiting for the light

    // Crossings walked without waiting. Stricter, since nothing but the track supports them.
    const val DIRECT_MIN_TRACK_M = 10.0 // on a short crossing, GPS noise alone could cover less
    const val DIRECT_MAX_FIX_ERROR_M = 15f
    const val DIRECT_MAX_ASIDE_M = 5.0 // on average; the opposite pavement can be 10 m away
    const val DIRECT_MAX_SPEED = 3.5 // excludes bikes and cars on the road alongside
    const val DIRECT_MAX_GAP_MS = 5_000L
    const val TRACK_KEPT_MS = 120_000L
}
