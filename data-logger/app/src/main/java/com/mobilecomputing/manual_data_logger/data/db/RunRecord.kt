package com.mobilecomputing.manual_data_logger.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/** How a run came about: recorded, or following a route the user kept or had just planned. */
enum class RunKind { RECORDED, SAVED, PLANNED }

/**
 * A run the user did, kept for its pace: every position with its time, not only its line. It is a location trace: it
 * stays on the phone, and is never sent to the cloud.
 *
 * Its stops are not stored: they are found again from [trace] each time it is shown, as the crossings change.
 *
 * @property routeId the saved route it followed, or the one it was saved as; it may have been deleted since
 * @property routeName as it was then; null for a planned route that was not saved
 * @property arrived false for a route stopped before its end
 */
@Entity(tableName = "run_records")
data class RunRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val kind: RunKind,
    val routeId: Long?,
    val routeName: String?,
    val startedAt: Long, // by GpsClock
    val metres: Double,
    val durationMs: Long, // pauses left out, a wait to leave included
    val arrived: Boolean,
    val trace: String, // see TraceCodec
    val cuts: String, // where the pauses were cut out, see TraceCodec
    val startWaits: String // the waits for the best moment to leave, see TraceCodec
)

/** A run as the list shows it, without its trace, which can be long. */
data class RunSummary(
    val id: Long,
    val kind: RunKind,
    val routeId: Long?,
    val routeName: String?,
    val startedAt: Long,
    val metres: Double,
    val durationMs: Long,
    val arrived: Boolean
)
