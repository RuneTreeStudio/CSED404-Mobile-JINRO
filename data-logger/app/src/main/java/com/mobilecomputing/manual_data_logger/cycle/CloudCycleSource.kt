package com.mobilecomputing.manual_data_logger.cycle

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart

/**
 * The cycles of the [cloud], made from everyone's logs. A light it does not know yet, because its logs
 * were not sent or not used so far, keeps the cycle worked out on the [phone].
 *
 * @param cloud by light id, null if nothing was ever downloaded
 */
class CloudCycleSource(cloud: Flow<Map<String, LightCycle>?>, phone: CycleSource) : CycleSource {
    private val fromPhone: Flow<Map<String, LightCycle>?> = phone.cycles

    // The phone takes a while: do not make the cycles of the cloud wait for it.
    override val cycles: Flow<Map<String, LightCycle>> =
        combine(cloud, fromPhone.onStart { emit(null) }) { theirs, ours ->
            if (theirs == null) ours else ours.orEmpty() + theirs
        }.filterNotNull()
}
