package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A route the user kept, to run it again: a run they recorded, or a route they planned. It is a location trace: it
 * stays on the phone, and is never sent to the cloud.
 *
 * A recorded run does not keep its lights: they are found again from [line] each time, as the crossings change. A
 * planned route keeps the lights the planner found, in [lights]: it crosses where the streets of the planner do, set back
 * from the crossings, so its lights could not be found again from its line.
 */
@Entity(tableName = "run_routes")
data class RunRoute(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val createdAt: Long, // when the run started, by GpsClock
    val metres: Double,
    val durationMs: Long, // pauses left out; for a planned route, at the pace it was planned for, without the waits
    val line: String, // see LineCodec
    val lights: String? = null // see LightsCodec; null for a recorded run
) {
    val planned: Boolean get() = lights != null
}
