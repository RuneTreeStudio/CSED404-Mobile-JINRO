package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.cycle.CycleConfig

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

    /**
     * What crossing a street costs, on top of the wait, in seconds of running. It takes no time in the search: this only
     * keeps a route from crossing for nothing, where a light that is green, or a street without one, would cost 0.
     * With such ties, planning again after each light could cross back and forth at once, forever.
     */
    const val CROSSING_COST_S = 1.0

    const val MAX_TO_STREET_M = 300.0 // a place further than this from any junction is not on the map

    // Following a route, along the middle of its streets, while it is drawn on the pavements: they can be 20 m away.
    const val OFF_ROUTE_M = 35.0 // on top of the accuracy of the position
    const val OFF_ROUTE_MS = 8_000L // away for this long, the runner has left the route
    const val MAX_ACCURACY_M = 50.0 // a rougher position says nothing
    const val LOOK_BACK_M = 30.0
    const val LOOK_AHEAD_M = 150.0
    const val MAX_SPEED = 7.0 // m/s, to look further ahead after a time without position
    const val ARRIVED_M = 20.0

    // The runner's real pace, see PaceMeter.
    const val MIN_MOVING_SPEED = 1.0 // m/s: slower, they are stopping or starting at a light
    const val PACE_WINDOW_MS = 120_000L // long enough for a few fixes far from lights, where GPS is read every 10 s
    const val MIN_PACE_FIXES = 8
    const val PACE_CHANGE = 0.10 // further from the planned pace, the waits foreseen no longer hold
    const val PACE_REPLAN_MS = 60_000L // at most one new plan a minute for the pace

    /** How often the waits and the time of arrival shown are taken again during a run, see SteadyAhead. */
    const val SHOWN_WAITS_MS = 5_000L

    // The delay to set off once the light is green, see StartupMeter.
    const val STARTUP_S = CycleConfig.DELAY_MIDDLE_S // the typical one of people who walk, until the runner's is known
    const val MAX_STARTUP_S = 8.0 // later, the forecast was off, or the runner was not waiting for this green
    const val MIN_STOP_MS = 3_000L // a shorter stop is not a wait at a light
    const val MIN_STARTUPS = 3
    const val STARTUP_LIGHT_M = 30.0 // waiting this close before a light of the route, the runner waits for it

    // When to leave, see Departure.
    const val START_WINDOW_S = 60.0 // longer, the runner would rather go
    const val START_STEP_S = 5.0
    const val START_GAIN_S = 5.0 // what waiting at the start must save, or the runner leaves now
    const val DEPARTURE_OFF_MS = 5_000L // leaving earlier or later than this, the route is planned again
    const val DEPARTED_M = 20.0 // this far along the route, the runner has left, even if GPS gave no speed

    const val TURN_BACK_S = 20.0 // what turning round must save at least, when planning again

    // Recording a run, see TrackRecorder.
    const val TRACK_MIN_STEP_M = 5.0 // closer to the last position kept, GPS is drifting around a runner who waits
    const val TRACK_MAX_JUMPS = 3 // positions too far to have been run to, before they are believed
    const val MIN_RUN_M = 100.0 // a route followed for less is not kept as a run: its pace would mean nothing

    // The pace of a run, see RunPace.
    const val PACE_GAP_MS = 10_000L // longer without a position, the line is broken: nothing is known in between
    const val PACE_SMOOTH_MS = 2_000L // the speed is the median over this much on either side

    // The lights a recorded run went across, see lightsAlong.
    const val TRACK_LIGHT_ALONG_M = 12.0 // further from the crossing along the road, the run did not use it
    const val TRACK_LIGHT_SIDE_M = 3.0 // how far beyond the middle of the road each side must be, at least
    const val TRACK_LIGHT_SIDE_SHARE = 0.35 // and as a share of the length of the crossing
}

/** What a street is like to run along. [weight] multiplies the time spent on it; 1 is the best. */
enum class StreetKind(val weight: Double) {
    PATH(1.0), // pavements, parks, paths along the river
    QUIET(1.1), // residential and service streets
    MEDIUM(1.2), // tertiary roads
    MAIN(1.4), // secondary and primary roads
    STEPS(2.0)
}
