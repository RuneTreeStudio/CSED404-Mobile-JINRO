package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The pedestrian light of a crossing, numbered when it is first logged.
 *
 * Both directions of a crossing share one light. Rows are never removed, so a number always means
 * the same light.
 */
@Entity(tableName = "traffic_lights", indices = [Index("crossingId", unique = true)])
data class TrafficLight(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L, // shown as "Light #…" ("Feu n° …")
    val crossingId: String
)
