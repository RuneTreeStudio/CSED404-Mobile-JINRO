package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Someone walked across a crossing, which suggests its light was green from [datetime] to
 * [endDatetime]. If they waited first, it probably turned green just before [datetime].
 *
 * This is an estimate: people react late and cross on red. It is kept apart from
 * [TrafficLightPoint] observations, and must be labelled when shown next to them.
 */
@Entity(tableName = "inferred_greens")
data class InferredGreen(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val crossingId: String,
    val crossingDirection: CrossingDirection,
    val datetime: Long, // when the user started walking
    val endDatetime: Long, // when they were nearly across; the light may have stayed green longer
    val waitDurationMs: Long, // 0 if they did not wait
    val confidence: Float // 0 - 1
)
