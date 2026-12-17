package com.mobilecomputing.manual_data_logger.sensing

import com.mobilecomputing.manual_data_logger.geo.offsetMetres

/** Chooses how hard to sample, from the distance to the nearest crossing with a signal. */
class PollingPolicy {
    var tier = Tier.NEAR // until the first fix, when the distance is unknown
        private set

    private var anchor: Fix? = null

    fun update(nowMs: Long, fix: Fix, distanceToCrossing: Double?, motion: Motion, motionSinceMs: Long): Tier {
        val distance = distanceToCrossing ?: Double.MAX_VALUE
        val byDistance = when {
            distance <= SensingConfig.AT_CROSSING_ENTER_M -> Tier.AT_CROSSING
            tier == Tier.AT_CROSSING && distance <= SensingConfig.AT_CROSSING_EXIT_M -> Tier.AT_CROSSING
            distance <= SensingConfig.NEAR_ENTER_M -> Tier.NEAR
            (tier == Tier.NEAR || tier == Tier.AT_CROSSING) && distance <= SensingConfig.NEAR_EXIT_M -> Tier.NEAR
            else -> Tier.FAR
        }

        val pause = if (byDistance == Tier.AT_CROSSING) {
            SensingConfig.AT_CROSSING_TIMEOUT_MS
        } else {
            SensingConfig.STATIONARY_AFTER_MS
        }
        val still = motion == Motion.WAITING && nowMs - motionSinceMs >= pause
        val moved = anchor?.let {
            offsetMetres(it.latitude, it.longitude, fix.latitude, fix.longitude).length >
                SensingConfig.STATIONARY_EXIT_M + fix.accuracy
        } ?: false

        tier = when {
            still && !moved -> Tier.STATIONARY
            else -> byDistance
        }
        if (tier != Tier.STATIONARY) anchor = null else if (anchor == null) anchor = fix
        return tier
    }
}
