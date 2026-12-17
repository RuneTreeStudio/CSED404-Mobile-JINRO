package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.geo.normalizeDegrees

/**
 * Picks the most trustworthy heading: GPS course when moving, compass when stopped with the phone
 * in hand, otherwise the direction the user arrived from. A pocketed phone's compass means nothing by
 * itself, see [WalkCompass].
 */
class HeadingSelector {
    private class CompassReading(val elapsedMs: Long, val magnetic: Float, val tilt: Float)

    private var compass: CompassReading? = null
    private var lastCourse: Float? = null
    private var lastCourseMs = 0L

    /** Magnetic declination at the user's position, degrees east of true north. */
    var declination = 0f
    var screenOn = false

    fun onCompass(elapsedMs: Long, magneticDegrees: Float, tiltDegrees: Float) {
        compass = CompassReading(elapsedMs, magneticDegrees, tiltDegrees)
    }

    fun onFix(fix: Fix) {
        val course = usableCourse(fix) ?: return
        lastCourse = course
        lastCourseMs = fix.elapsedMs
    }

    fun select(nowMs: Long, fix: Fix, motion: Motion): Heading? {
        if (motion != Motion.WAITING) {
            usableCourse(fix)?.let {
                return Heading(it.toDouble(), SensingConfig.COURSE_SIGMA_DEG, HeadingSource.COURSE)
            }
        }
        compass?.let {
            val fresh = nowMs - it.elapsedMs <= SensingConfig.COMPASS_MAX_AGE_MS
            if (screenOn && fresh && it.tilt <= SensingConfig.COMPASS_MAX_TILT_DEG) {
                return Heading(
                    normalizeDegrees(it.magnetic.toDouble() + declination),
                    SensingConfig.COMPASS_SIGMA_DEG,
                    HeadingSource.COMPASS
                )
            }
        }
        return lastCourse
            ?.takeIf { nowMs - lastCourseMs <= SensingConfig.APPROACH_MAX_AGE_MS }
            ?.let { Heading(it.toDouble(), SensingConfig.APPROACH_SIGMA_DEG, HeadingSource.APPROACH) }
    }

    private fun usableCourse(fix: Fix): Float? = fix.course?.takeIf {
        (fix.speed ?: 0f) >= SensingConfig.COURSE_MIN_SPEED &&
            (fix.courseAccuracy ?: 0f) <= SensingConfig.COURSE_MAX_ERROR_DEG
    }
}
