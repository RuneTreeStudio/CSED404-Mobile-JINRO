package com.mobilecomputing.manual_data_logger.data.cloud

import com.mobilecomputing.manual_data_logger.data.db.InferredGreen
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint

/**
 * A local row the cloud has not received. Shown in the settings, where it can be deleted.
 *
 * [sendable] is false for a tap that is not assigned to a crossing: it is never uploaded (the
 * crossing id is the only place information the cloud gets), so it would stay in this list until it
 * is assigned in the list tab or deleted.
 */
data class PendingEvent(
    val key: String, // stable, for the list
    val datetime: Long,
    val crossingId: String?,
    val kind: Kind,
    val sendable: Boolean,
    val point: TrafficLightPoint? = null,
    val green: InferredGreen? = null,
) {
    enum class Kind { TAP_RED, TAP_GREEN, CROSSING }
}
