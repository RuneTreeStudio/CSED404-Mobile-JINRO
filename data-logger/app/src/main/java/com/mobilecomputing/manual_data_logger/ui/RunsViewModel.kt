package com.mobilecomputing.manual_data_logger.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import com.mobilecomputing.manual_data_logger.data.db.RunKind
import com.mobilecomputing.manual_data_logger.data.db.RunRecord
import com.mobilecomputing.manual_data_logger.data.db.RunRoute
import com.mobilecomputing.manual_data_logger.data.db.RunSummary
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.routing.GeoPoint
import com.mobilecomputing.manual_data_logger.routing.LightsCodec
import com.mobilecomputing.manual_data_logger.routing.LineCodec
import com.mobilecomputing.manual_data_logger.routing.Route
import com.mobilecomputing.manual_data_logger.routing.RunTrace
import com.mobilecomputing.manual_data_logger.routing.TraceCodec
import com.mobilecomputing.manual_data_logger.routing.TrackState
import com.mobilecomputing.manual_data_logger.routing.toSaved
import com.mobilecomputing.manual_data_logger.sensing.SensingSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A run opened to show its pace, decoded, with the way it went for the map. */
class OpenRun(val record: RunRecord, val trace: RunTrace, val line: List<GeoPoint>)

/**
 * The run being recorded, the routes kept to run again, recorded or planned, and every run done, for its pace. The
 * recording itself lives in [SensingSession]; a route followed is kept as a run by [RouteViewModel].
 */
class RunsViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getDatabase(application)
    private val dao = db.runRouteDao()
    private val records = db.runRecordDao()

    val track: StateFlow<TrackState?> = SensingSession.track

    /** Newest first. */
    val saved: StateFlow<List<RunRoute>> = dao.getAllFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Every run done, recorded or following a route, newest first. */
    val runs: StateFlow<List<RunSummary>> = records.summariesFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The run recorded, in time, for its pace before it is saved. */
    fun recordedTrace(): RunTrace? = SensingSession.trackTrace

    /** When the run being recorded started, by the clock compared with the lights. */
    val startedAt: Long get() = SensingSession.trackStartedAt

    fun startRecording() = SensingSession.startTrack()

    fun pause() = SensingSession.pauseTrack()

    fun resume() = SensingSession.resumeTrack()

    fun finish() = SensingSession.finishTrack()

    fun reopen() = SensingSession.reopenTrack()

    fun discard() = SensingSession.discardTrack()

    /** Keeps the finished run as a habit route, and as a run for its pace, then forgets the recording. */
    fun save(name: String) {
        val track = track.value?.takeIf { it.finished } ?: return
        val line = SensingSession.trackLine
        val trace = SensingSession.trackTrace
        val route = RunRoute(
            name = name.trim().ifEmpty { defaultRunName(startedAt) },
            createdAt = startedAt,
            metres = track.metres,
            durationMs = track.activeBeforeMs,
            line = LineCodec.encode(line)
        )
        SensingSession.discardTrack()
        if (line.size < 2) return
        viewModelScope.launch {
            if (trace == null) dao.insert(route)
            else db.saveRecordedRun(route, recordOf(route, trace))
        }
    }

    private fun recordOf(route: RunRoute, trace: RunTrace) = RunRecord(
        kind = RunKind.RECORDED,
        routeId = null, // set as the route is saved
        routeName = route.name,
        startedAt = route.createdAt,
        metres = route.metres,
        durationMs = route.durationMs,
        arrived = true,
        trace = TraceCodec.encode(trace.samples),
        cuts = TraceCodec.encodeCuts(trace.cuts),
        startWaits = TraceCodec.encodeSpans(trace.startWaits)
    )

    /** One run with its trace, or null if it was deleted. */
    suspend fun open(id: Long): OpenRun? {
        val record = records.get(id) ?: return null
        return withContext(Dispatchers.Default) {
            val trace = RunTrace(
                samples = TraceCodec.decode(record.trace),
                cuts = TraceCodec.decodeCuts(record.cuts),
                startWaits = TraceCodec.decodeSpans(record.startWaits),
                durationMs = record.durationMs,
                metres = record.metres
            )
            OpenRun(record, trace, trace.line())
        }
    }

    fun deleteRun(id: Long) {
        viewModelScope.launch { records.delete(id) }
    }

    /** Keeps a planned route with its lights, to run it again as it is. */
    fun savePlanned(name: String, planned: Route) {
        val saved = planned.toSaved()
        if (saved.line.size < 2) return
        val nowMs = GpsClock.nowMs()
        val route = RunRoute(
            name = name.trim().ifEmpty { defaultPlannedName(nowMs) },
            createdAt = nowMs,
            metres = saved.metres,
            durationMs = ((planned.seconds - planned.waitSeconds) * 1000).toLong(),
            line = LineCodec.encode(saved.line),
            lights = LightsCodec.encode(saved.lights)
        )
        viewModelScope.launch { dao.insert(route) }
    }

    fun rename(route: RunRoute, name: String) {
        val trimmed = name.trim().takeIf { it.isNotEmpty() } ?: return
        viewModelScope.launch { dao.rename(route.id, trimmed) }
    }

    fun delete(route: RunRoute) {
        viewModelScope.launch { dao.delete(route.id) }
    }
}
