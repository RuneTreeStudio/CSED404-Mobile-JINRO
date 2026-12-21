package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.cycle.Forecast
import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.cycle.at

/** All that planning needs to know about the lights. */
fun interface LightWaits {
    /** Seconds to wait before crossing, for someone who gets there at [epochMs]. Null if the cycle is not known. */
    fun secondsAt(lightId: String, epochMs: Long): Double?
}

/** The waits that the estimated cycles foresee. */
class CycleWaits(cycles: List<LightCycle>) : LightWaits {
    private val byLight = cycles.associateBy { it.lightId }

    /** How long a whole cycle of the light lasts around [epochMs], if it is known. */
    fun cycleSeconds(lightId: String, epochMs: Long): Double? =
        (byLight[lightId]?.at(epochMs) as? Forecast.Known)?.pattern?.cycleSeconds?.toDouble()

    /** How far the least sure light of [route] can be trusted, for a departure at [epochMs]; null without any. */
    fun reliability(route: Route, epochMs: Long): Double? =
        route.lights.mapNotNull { (byLight[it.lightId]?.at(epochMs) as? Forecast.Known)?.reliability }.minOrNull()

    /** The longest cycle among the lights of [route]. */
    fun longestCycle(route: Route, epochMs: Long): Double? =
        route.lights.mapNotNull { cycleSeconds(it.lightId, epochMs) }.maxOrNull()

    override fun secondsAt(lightId: String, epochMs: Long): Double? {
        val forecast = byLight[lightId]?.at(epochMs) as? Forecast.Known ?: return null
        val left = forecast.secondsLeft.toDouble()
        return when {
            !forecast.isGreen -> left
            left >= RoutingConfig.MIN_GREEN_LEFT_S -> 0.0
            else -> left + forecast.pattern.cycleSeconds - forecast.pattern.greenLength.seconds
        }
    }
}

/**
 * Nobody sets off at the very second of the green: they react, look, then pick up speed. After each stop, the runner
 * loses [seconds] more, so the next lights are reached that much later.
 */
class WithStartup(private val waits: LightWaits, private val seconds: Double) : LightWaits {
    override fun secondsAt(lightId: String, epochMs: Long): Double? =
        waits.secondsAt(lightId, epochMs)?.let { if (it > 0) it + seconds else it }
}
