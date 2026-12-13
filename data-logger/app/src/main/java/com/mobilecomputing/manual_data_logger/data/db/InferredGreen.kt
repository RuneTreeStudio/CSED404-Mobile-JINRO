package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Someone waited at a crossing and then walked across it.
 *
 * This suggests the light was green at [datetime]. It does not say when it turned green, and the
 * user may have crossed on red, so it must never be mixed with [TrafficLightPoint] observations.
 */
@Entity(tableName = "inferred_greens")
data class InferredGreen(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val crossingId: String,
    val crossingDirection: CrossingDirection,
    val datetime: Long, // when the user started walking
    val waitDurationMs: Long,
    val confidence: Float // 0 - 1
)
