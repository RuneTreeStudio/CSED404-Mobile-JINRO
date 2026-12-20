package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class SignalStatus {
    TAGGED, // OSM says the crossing has signals
    NEAR, // estimated: a traffic signal is within 35 m
    NONE, // no sign of a signal in OSM
    CONFIRMED // the user recorded a signal here
}

enum class CrossingGeometry {
    MAPPED, // drawn as a line in OSM
    DERIVED, // a point in OSM, drawn perpendicular to its road
    IMAGERY, // missing from OSM, traced once from satellite imagery (tools/trace_crossings.py)
    USER // added in the app from position and heading
}

enum class CrossingDirection { A_TO_B, B_TO_A }

/** A crosswalk as the segment between its two kerb ends, A and B. */
@Entity(tableName = "crossings")
data class Crossing(
    @PrimaryKey
    val id: String, // osm:way/…, osm:node/… or local:… (added in the app, or traced from imagery)
    val latA: Double,
    val lonA: Double,
    val latB: Double,
    val lonB: Double,
    val signal: SignalStatus,
    val geometry: CrossingGeometry
) {
    val hasSignal: Boolean get() = signal != SignalStatus.NONE

    companion object {
        /** Parses the file written by tools/fetch_crossings.py. */
        fun parseTsv(lines: Sequence<String>): List<Crossing> = lines
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val f = line.split('\t')
                Crossing(
                    id = f[0],
                    latA = f[1].toDouble(),
                    lonA = f[2].toDouble(),
                    latB = f[3].toDouble(),
                    lonB = f[4].toDouble(),
                    signal = SignalStatus.valueOf(f[5]),
                    geometry = CrossingGeometry.valueOf(f[6])
                )
            }
            .toList()
    }
}
