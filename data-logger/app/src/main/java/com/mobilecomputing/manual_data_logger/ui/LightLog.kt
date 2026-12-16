package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.CyclePattern
import com.mobilecomputing.manual_data_logger.cycle.LightLogs
import com.mobilecomputing.manual_data_logger.cycle.Observation
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingDirection
import com.mobilecomputing.manual_data_logger.data.db.InferredGreen
import com.mobilecomputing.manual_data_logger.data.db.TrafficLight
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import com.mobilecomputing.manual_data_logger.sensing.SensingConfig
import com.mobilecomputing.manual_data_logger.sensing.directedFrom
import com.mobilecomputing.manual_data_logger.sensing.distanceFrom
import com.mobilecomputing.manual_data_logger.sensing.offsetMetres
import kotlin.math.abs

private const val ASSIGN_RADIUS_M = 60.0 // positions taken without a recent fix can be stale
private const val MAX_ASSIGN_CHOICES = 6
private const val CHANGE_WITHIN_MS = 240_000L // two colours tapped this close frame a change

/** One timestamped state of a light. */
sealed interface LightEntry {
    val datetime: Long
    val isRed: Boolean
    val direction: CrossingDirection?

    /** The user saw it and tapped it. */
    data class Tapped(val point: TrafficLightPoint) : LightEntry {
        override val datetime get() = point.datetime
        override val isRed get() = point.isRed
        override val direction get() = point.crossingDirection
    }

    /**
     * Worked out from the user walking across.
     *
     * @property turnedGreen they waited for it, so it was red just before
     * @property contradicted they tapped red meanwhile, so they crossed on red
     */
    data class Inferred(
        val green: InferredGreen,
        val turnedGreen: Boolean,
        val contradicted: Boolean
    ) : LightEntry {
        override val datetime get() = green.datetime
        override val isRed get() = false
        override val direction get() = green.crossingDirection
    }
}

/** A physical light and everything known about it, latest first. [entries] is never empty. */
data class LoggedLight(val number: Long, val crossing: Crossing, val entries: List<LightEntry>) {
    val latest: LightEntry
        get() = entries.firstOrNull { it !is LightEntry.Inferred || !it.contradicted } ?: entries.first()
}

/**
 * @property lights lights with at least one entry, the last one logged first
 * @property unassigned observations not linked to any light, latest first
 * @property numbers the number of every light ever logged, by crossing id
 */
data class LightLog(
    val lights: List<LoggedLight> = emptyList(),
    val unassigned: List<TrafficLightPoint> = emptyList(),
    val numbers: Map<String, Long> = emptyMap()
)

fun buildLightLog(
    lights: List<TrafficLight>,
    crossings: List<Crossing>,
    points: List<TrafficLightPoint>,
    greens: List<InferredGreen>
): LightLog {
    val crossingsById = crossings.associateBy { it.id }
    val pointsByCrossing = points.groupBy { it.crossingId }
    val greensByCrossing = greens.groupBy { it.crossingId }

    val logged = lights.mapNotNull { light ->
        // The user may have said since then that there is no signal here.
        val crossing = crossingsById[light.crossingId]?.takeIf { it.hasSignal } ?: return@mapNotNull null
        val taps = pointsByCrossing[light.crossingId].orEmpty()
        val entries = taps.map { LightEntry.Tapped(it) } +
            greensByCrossing[light.crossingId].orEmpty().map { interpret(it, taps) }
        if (entries.isEmpty()) null
        else LoggedLight(light.id, crossing, entries.sortedByDescending { it.datetime })
    }
    return LightLog(
        lights = logged.sortedByDescending { it.entries.first().datetime },
        unassigned = pointsByCrossing[null].orEmpty().sortedByDescending { it.datetime },
        numbers = lights.associate { it.crossingId to it.id }
    )
}

/** What the user tapped at the same light is certain, so it overrules what their walk suggests. */
private fun interpret(green: InferredGreen, taps: List<TrafficLightPoint>): LightEntry.Inferred {
    val waitedFrom = green.datetime - green.waitDurationMs
    val sawGreenEarlier = taps.any { !it.isRed && it.datetime >= waitedFrom && it.datetime < green.datetime }
    return LightEntry.Inferred(
        green,
        turnedGreen = green.waitDurationMs in 1..SensingConfig.MAX_RED_WAIT_MS && !sawGreenEarlier,
        contradicted = taps.any { it.isRed && it.datetime > green.datetime && it.datetime <= green.endDatetime }
    )
}

/**
 * The entries of this light under the pattern each belongs to, the group with the latest entry first. Only
 * with several patterns: otherwise a single group, under the only pattern if there is one. An entry the
 * estimation leaves out, a crossing on red, goes with the log nearest in time.
 */
fun LoggedLight.byPattern(patterns: List<CyclePattern>): List<Pair<CyclePattern?, List<LightEntry>>> {
    val logs = patterns.flatMapIndexed { i, pattern -> pattern.observations.map { it.atMs to i } }
    if (patterns.size < 2 || logs.isEmpty()) return listOf(patterns.singleOrNull() to entries)
    return entries
        .groupBy { entry -> logs.minBy { abs(it.first - entry.datetime) }.second }
        .map { (i, entries) -> patterns[i] to entries }
}

/** The logs as the cycle estimation reads them. */
fun LightLog.toCycleLogs(): List<LightLogs> = lights.map { light ->
    val crossing = light.crossing
    LightLogs(
        lightId = crossing.id,
        latitude = (crossing.latA + crossing.latB) / 2,
        longitude = (crossing.lonA + crossing.lonB) / 2,
        crossingLength = offsetMetres(crossing.latA, crossing.lonA, crossing.latB, crossing.lonB).length,
        observations = observations(light.entries.sortedBy { it.datetime })
    )
}

private fun observations(entries: List<LightEntry>): List<Observation> {
    var lastTap: LightEntry.Tapped? = null
    return entries.mapNotNull { entry ->
        when (entry) {
            is LightEntry.Tapped -> {
                val changed = lastTap?.let {
                    it.isRed != entry.isRed && entry.datetime - it.datetime <= CHANGE_WITHIN_MS
                } ?: false
                lastTap = entry
                Observation.Seen(entry.datetime, entry.isRed, entry.point.counterValue?.toIntOrNull(), changed)
            }
            is LightEntry.Inferred -> when {
                entry.contradicted -> null // crossed on red
                entry.turnedGreen ->
                    Observation.SetOff(entry.datetime, entry.datetime - entry.green.waitDurationMs)
                else -> Observation.Green(entry.datetime)
            }
        }
    }
}

/** Crossings with a signal that [point] may belong to, with their distance in metres. Nearest first. */
fun assignChoices(point: TrafficLightPoint, crossings: List<Crossing>): List<Pair<Crossing, Double>> =
    crossings
        .filter { it.hasSignal }
        .map { it to it.distanceFrom(point.latitude, point.longitude) }
        .filter { it.second <= ASSIGN_RADIUS_M }
        .sortedBy { it.second }
        .take(MAX_ASSIGN_CHOICES)

/** [this] linked to the crossing the user picked, seen from the kerb they were closest to. */
fun TrafficLightPoint.assignedTo(crossing: Crossing): TrafficLightPoint = copy(
    crossingId = crossing.id,
    crossingDirection = crossing.directedFrom(latitude, longitude).minBy { it.near.length }.direction,
    matchConfidence = 1f
)
