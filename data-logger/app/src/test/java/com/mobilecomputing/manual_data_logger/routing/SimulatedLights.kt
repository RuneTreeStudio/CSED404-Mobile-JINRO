package com.mobilecomputing.manual_data_logger.routing

import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.geo.angleBetween
import com.mobilecomputing.manual_data_logger.geo.axis
import com.mobilecomputing.manual_data_logger.geo.offsetMetres
import java.util.Random

/** A made-up signal plan. [greenStart] is in seconds from any start of a cycle. */
data class SimulatedLight(val cycle: Double, val greenStart: Double, val greenLength: Double)

/** The share of signal controllers of Incheon on each cycle in the evening, from 100 to 200 s. See config.py. */
private val CYCLES = mapOf(
    100 to 190, 110 to 159, 120 to 318, 130 to 156, 140 to 307, 150 to 623, 160 to 602, 170 to 224, 180 to 316, 190 to 77, 200 to 61
)

/**
 * Invents a plan for every light of Pohang. The lights within 60 m share a cycle, and those that cross streets at a right
 * angle take turns: one half of the cycle each.
 */
fun inventLights(crossings: List<Crossing>, random: Random): Map<String, SimulatedLight> {
    val lights = mutableMapOf<String, SimulatedLight>()
    val left = crossings.filter { it.hasSignal }.toMutableList()
    while (left.isNotEmpty()) {
        val first = left.first()
        val group = left.filter { offsetMetres(first.latA, first.lonA, it.latA, it.lonA).length <= 60 }
        left -= group.toSet()

        var draw = random.nextInt(CYCLES.values.sum())
        val cycle = CYCLES.entries.first { (_, count) -> draw -= count; draw < 0 }.key.toDouble()
        val start = random.nextDouble() * cycle
        for (light in group) {
            val axis = light.axis(CrossingDirection.A_TO_B)
            val turn = angleBetween(axis.bearing, first.axis(CrossingDirection.A_TO_B).bearing)
            val sameStreet = turn <= 45 || turn >= 135
            lights[light.id] = SimulatedLight(
                cycle = cycle,
                greenStart = if (sameStreet) start else start + cycle / 2,
                greenLength = (12 + 0.6 * axis.length).coerceAtMost(cycle / 2)
            )
        }
    }
    return lights
}

/** The waits at these lights. Those that are missing are not known. */
class SimulatedWaits(private val lights: Map<String, SimulatedLight>) : LightWaits {
    override fun secondsAt(lightId: String, epochMs: Long): Double? {
        val light = lights[lightId] ?: return null
        val elapsed = (epochMs / 1000.0 - light.greenStart).mod(light.cycle)
        val canStillCross = elapsed <= light.greenLength - RoutingConfig.MIN_GREEN_LEFT_S
        return if (canStillCross) 0.0 else light.cycle - elapsed
    }
}
