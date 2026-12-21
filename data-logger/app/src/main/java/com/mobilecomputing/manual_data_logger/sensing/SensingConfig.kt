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
    // On the crossing itself, past what the kerb match covers, it is kept until the far kerb.
    const val ON_CROSSING_FROM_M = 3.0
    const val ON_CROSSING_ASIDE_M = 5.0 // or the fix's accuracy, if worse
    const val KERB_OFFSET_SIGMA_M = 3.0 // standing back from the kerb, plus map error
    const val COURSE_SIGMA_DEG = 20.0
    const val COMPASS_SIGMA_DEG = 25.0
    const val APPROACH_SIGMA_DEG = 60.0
    const val NO_MATCH_WEIGHT = 0.05 // likelihood given to "none of these crossings"
    const val MATCH_MIN_CONFIDENCE = 0.75 // to be matched among other candidates, or to be sure of one alone
    const val CANDIDATE_MIN_CONFIDENCE = 0.1
    const val MAX_CANDIDATES = 3
    const val PROBABLE_SIGNAL_WEIGHT = 0.25 // alone, it is still matched; next to a sure one at the same distance, it loses

    // Heading
    const val COURSE_MIN_SPEED = 0.8 // m/s; GPS course is noise below this
    const val COURSE_MAX_ERROR_DEG = 45f
    const val COMPASS_MAX_TILT_DEG = 65f // beyond this the phone is upright and azimuth is unreliable
    const val COMPASS_MAX_AGE_MS = 2_000L
    const val APPROACH_MAX_AGE_MS = 180_000L

    // Motion
    const val ACCEL_MAX_AGE_MS = 1_000L
    const val STILL_ACCEL_STD = 0.6 // m/s²
    const val MOVING_ACCEL_STD = 1.2
    const val EDGE_ACCEL_STD = 0.75 // over half a second, where a movement begins or ends
    const val STEP_RHYTHM = 0.55 // on two real walks: steps 0.6 - 0.95, handling the phone 0.2 - 0.5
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
    const val MOVED_FRACTION = 0.5 // on a short crossing, the wait itself may look like the far kerb
    const val MIN_MOVED_M = 4.0
    const val MAX_TRACK_ERROR_DEG = 25.0
    const val MAX_FIX_ERROR_M = 20f
    const val MIN_CROSSING_SPEED = 0.6
    const val CROSSING_GRACE_MS = 10_000L
    const val MAX_PEDESTRIAN_SPEED = 6.0
    const val MAX_RED_WAIT_MS = 200_000L // longer than any red light: not waiting for the light
    const val SAME_WALK_MS = 30_000L // the same crossing again this soon is the same walk, seen twice
    const val RECROSS_MS = 90_000L // and in the same direction: they cannot have come back yet

    // Crossings walked without waiting. Stricter, since nothing but the track supports them.
    const val DIRECT_MIN_TRACK_M = 10.0 // on a short crossing, GPS noise alone could cover less
    const val DIRECT_MAX_FIX_ERROR_M = 15f
    const val DIRECT_MAX_ASIDE_M = 5.0 // on average; the opposite pavement can be 10 m away
    const val DIRECT_MAX_SPEED = 3.5 // excludes bikes and cars on the road alongside
    const val DIRECT_MAX_GAP_MS = 5_000L
    const val TRACK_KEPT_MS = 120_000L

    // Vehicles, see VehicleGuard. A bus stopping at a light and setting off again looks like someone who waited.
    const val VEHICLE_SPEED = 7.0 // m/s: faster than anyone runs for long
    const val NO_STEPS_SPEED = 2.5 // m/s: faster than walking, so without steps it is a ride
    const val RIDING_FIXES = 3 // a few seconds, not one odd fix
    const val VEHICLE_BEFORE_MS = 60_000L // before the wait: how they came
    const val VEHICLE_AFTER_MS = 20_000L // after setting off: a bus is at speed by then
    const val VEHICLE_HOLD_MS = 120_000L // stopped in traffic, still in the vehicle
    const val VEHICLE_KEPT_MS = 300_000L // longer than any red light, plus the time around it

    // Direction from how the phone is turned, see WalkCompass. For when GPS cannot be followed.
    const val STRAIGHT_MS = 26_000L // GPS needs about this long to show the right direction after a turn
    const val STRAIGHT_TURN_DEG = 20.0
    const val COURSE_WINDOW_MS = 8_000L
    const val ANGLES_MIN = 5 // one per second of straight walking
    const val ANGLES_ENOUGH = 20 // worth waiting for
    const val ANGLES_KEPT = 60
    const val ANGLE_SPREAD_DEG = 35.0
    const val ANGLE_SIGMA_DEG = 20.0 // GPS direction between buildings, even when it claims 10
    const val WALK_SIGMA_DEG = 18.0 // people cross at a slant
    const val HAND_SIGMA_DEG = 15.0 // how far from straight ahead a phone in the hand points
    const val COMPASSES_APART_DEG = 45.0
    const val POOR_FIX_ERROR_M = 22f // 68%; GPS claims 3
    const val GOOD_FIX_ERROR_M = 8f // when it keeps up with the steps
    const val GPS_BEHIND_M = 4.0 // after 12 s: at most 3.5 in the open, at least 4.5 between buildings
    const val GPS_NOTICES_MS = 7_000L
    const val GPS_FOLLOWED_MS = 13_000L
    const val WALKING_PACE = 1.35 // m/s
    const val VETO_DEG = 60.0
    const val TURNED_BACK_DEG = 90.0 // up to 71 as people really set off from a kerb

    const val SET_OFF_DIRECTION_MS = 8_000L // later, they may have turned
    const val SET_OFF_WALK_MS = 35_000L // time to walk any crossing; the longest in Pohang is 49 m
    const val SET_OFF_MIN_WALK_MS = 8_000L
    const val SET_OFF_TURN_DEG = 40.0
    const val SHORT_WAIT_MS = 15_000.0
    const val SHORT_WAIT_DOUBT = 8
    const val SET_OFF_DECIDED_MS = 120_000L // with whatever was learned by then
    const val FAST_PACE = 1.8 // m/s, so that no one is across sooner
}
