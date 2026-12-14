package com.mobilecomputing.manual_data_logger.data.location

import android.os.Build
import android.os.SystemClock

/**
 * The time of the GPS satellites. Nothing corrects the phone's own clock without a network: it was found
 * 2.7 s fast after two walks, which is more than a forecast is off.
 *
 * Use it for everything that is compared with a light, when saving as well as when forecasting.
 */
object GpsClock {
    /** The phone's own time if GPS has none. */
    fun nowMs(): Long = gpsMs() ?: System.currentTimeMillis()

    /** Null until there has been a position since the phone started, and before Android 10. */
    fun gpsMs(): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            SystemClock.currentGnssTimeClock().millis()
        } catch (_: RuntimeException) { // a DateTimeException, which old Android versions do not have
            null
        }
    }
}
