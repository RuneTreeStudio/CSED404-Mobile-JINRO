package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A run the user recorded and kept, to run it again. It is a location trace: it stays on the phone, and is never sent
 * to the cloud. Its lights are not kept, but found again from [line] each time, as the crossings change.
 */
@Entity(tableName = "run_routes")
data class RunRoute(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val createdAt: Long, // when the run started, by GpsClock
    val metres: Double,
    val durationMs: Long, // pauses left out
    val line: String // see LineCodec
)
