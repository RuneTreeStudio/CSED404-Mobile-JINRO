package com.mobilecomputing.manual_data_logger.cycle

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Estimates the cycles on the phone, again each time the logs change. Nothing is stored. */
class LocalCycleSource(
    logs: Flow<List<LightLogs>>,
    dispatcher: CoroutineDispatcher = Dispatchers.Default
) : CycleSource {
    override val cycles: Flow<Map<String, LightCycle>> = logs
        .distinctUntilChanged()
        .conflate() // skips what changed while it was busy
        .map(PatternFinder::find)
        .flowOn(dispatcher)
}
