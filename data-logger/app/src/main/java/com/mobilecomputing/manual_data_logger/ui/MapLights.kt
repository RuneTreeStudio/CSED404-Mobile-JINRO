package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.data.db.Crossing

/**
 * A light of the cycle map.
 *
 * @property logged what this user logged there. Null if they never did.
 */
data class MapLight(val crossing: Crossing, val logged: LoggedLight?)

/**
 * The lights whose cycle the cloud estimated. One the user just logged comes once the cloud has used the log.
 *
 * A crossing that someone else added by hand is left out: the cloud does not know where it is.
 */
fun mapLights(log: LightLog, crossings: List<Crossing>, cycles: Map<String, LightCycle>?): List<MapLight> {
    val logged = log.lights.associateBy { it.crossing.id }
    return crossings
        .filter { cycles?.containsKey(it.id) == true }
        // OpenStreetMap misses some signals that others have seen, but this user's word that there is none holds.
        .filter { it.hasSignal || it.id !in log.numbers }
        .map { MapLight(it, logged[it.id]) }
}

/** The lights of OpenStreetMap, and the user's own, that have no cycle in [shown] yet. */
fun lightsToLog(crossings: List<Crossing>, shown: List<MapLight>): List<Crossing> {
    val known = shown.mapTo(HashSet()) { it.crossing.id }
    return crossings.filter { it.hasSignal && it.id !in known }
}
