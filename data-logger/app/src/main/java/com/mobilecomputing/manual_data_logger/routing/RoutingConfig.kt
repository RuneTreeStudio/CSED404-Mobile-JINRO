package com.mobilecomputing.manual_data_logger.routing

/** Starting values, to be tuned with RouteSimulation. */
object RoutingConfig {
    const val MAX_DETOUR = 1.15 // at most 15% longer than the shortest route

    /** A second stopped at a light counts as this many seconds of running. In simulation, 4 saves hardly more. */
    const val WAIT_WEIGHT = 2.0

    /** For a light whose cycle is not known: the average wait, for cycles of 120 to 180 s with 20 s of green. */
    const val UNKNOWN_WAIT_S = 55.0

    const val MIN_GREEN_LEFT_S = 5.0 // arriving later in the green than this, the runner waits for the next one

    /** Both halves of a wide road have the same light: it is waited for once. */
    const val SAME_CROSSING_M = 60.0

    const val MAX_TO_STREET_M = 300.0 // a place further than this from any junction is not on the map
}

/** What a street is like to run along. [weight] multiplies the time spent on it; 1 is the best. */
enum class StreetKind(val weight: Double) {
    PATH(1.0), // pavements, parks, paths along the river
    QUIET(1.1), // residential and service streets
    MEDIUM(1.2), // tertiary roads
    MAIN(1.4), // secondary and primary roads
    STEPS(2.0)
}
