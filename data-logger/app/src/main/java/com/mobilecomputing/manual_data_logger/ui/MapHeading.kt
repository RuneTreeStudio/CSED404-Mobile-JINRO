package com.mobilecomputing.manual_data_logger.ui

import android.hardware.GeomagneticField
import com.mobilecomputing.manual_data_logger.data.sensor.CompassReading
import com.mobilecomputing.manual_data_logger.geo.normalizeDegrees
import com.mobilecomputing.manual_data_logger.sensing.Heading
import com.mobilecomputing.manual_data_logger.sensing.HeadingSource
import com.mobilecomputing.manual_data_logger.sensing.SensingConfig
import kotlin.math.exp

private const val TURN_MS = 250.0 // the map covers two thirds of a turn in this time

/**
 * The direction to show on the map. Like [sensed], the one lights are matched with, but while GPS gives none it follows
 * the compass of the screen: that one is on wherever the user is, and several times a second.
 *
 * @param declination of magnetic north, in degrees east of true north
 */
fun shownHeading(sensed: Heading?, compass: CompassReading?, declination: Float): Heading? = when {
    sensed?.source == HeadingSource.COURSE -> sensed
    compass != null && compass.tilt <= SensingConfig.COMPASS_MAX_TILT_DEG -> Heading(
        normalizeDegrees(compass.magneticHeading.toDouble() + declination),
        SensingConfig.COMPASS_SIGMA_DEG,
        HeadingSource.COMPASS
    )
    else -> sensed
}

/** Of magnetic north, in degrees east of true north. */
fun declinationAt(latitude: Double, longitude: Double): Float =
    GeomagneticField(latitude.toFloat(), longitude.toFloat(), 0f, System.currentTimeMillis()).declination

/** Where an angle turning smoothly to [target] is after [elapsedMs], by the shorter side. */
fun turnTowards(current: Double, target: Double, elapsedMs: Long): Double {
    val left = normalizeDegrees(target - current + 180) - 180
    return normalizeDegrees(current + left * (1 - exp(-elapsedMs / TURN_MS)))
}

/** What the button over the map shows, and does when tapped. */
enum class LocateButton {
    NO_PERMISSION, // a crossed-out dot: asks for the position
    CENTER, // a dot: centres the map on the user
    COMPASS_OFF, // a grey compass: the map is on the user, north up or turned by hand; turns it where they face
    COMPASS_ON, // a coloured compass: the map turns where the user faces; puts the north back up
    NAV_OFF, // a grey arrow: a route is followed on a flat map; leans it back, seen from behind the runner
    NAV_ON // a coloured arrow: the route is seen from behind the runner; puts the map flat, north up
}

/**
 * While a route is chosen, the north stays up, so the compass cannot be turned on. While one is followed in its tab
 * ([navigating]), the button goes between the navigation view ([navView]) and the flat map instead.
 */
fun locateButton(
    granted: Boolean,
    following: Boolean,
    headingUp: Boolean,
    choosing: Boolean,
    navigating: Boolean = false,
    navView: Boolean = false
): LocateButton = when {
    !granted -> LocateButton.NO_PERMISSION
    !following -> LocateButton.CENTER
    navigating -> if (navView) LocateButton.NAV_ON else LocateButton.NAV_OFF
    headingUp && !choosing -> LocateButton.COMPASS_ON
    else -> LocateButton.COMPASS_OFF
}
