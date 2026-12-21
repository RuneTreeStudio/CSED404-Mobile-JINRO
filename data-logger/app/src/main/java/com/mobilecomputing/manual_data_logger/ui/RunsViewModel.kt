package com.mobilecomputing.manual_data_logger.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import com.mobilecomputing.manual_data_logger.data.db.RunRoute
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.routing.LightsCodec
import com.mobilecomputing.manual_data_logger.routing.LineCodec
import com.mobilecomputing.manual_data_logger.routing.Route
import com.mobilecomputing.manual_data_logger.routing.TrackState
import com.mobilecomputing.manual_data_logger.routing.toSaved
import com.mobilecomputing.manual_data_logger.sensing.SensingSession
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The run being recorded, and the routes kept to run again, recorded or planned. The recording itself lives in
 * [SensingSession].
 */
class RunsViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = AppDatabase.getDatabase(application).runRouteDao()

    val track: StateFlow<TrackState?> = SensingSession.track

    /** Newest first. */
    val saved: StateFlow<List<RunRoute>> = dao.getAllFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** When the run being recorded started, by the clock compared with the lights. */
    val startedAt: Long get() = SensingSession.trackStartedAt

    fun startRecording() = SensingSession.startTrack()

    fun pause() = SensingSession.pauseTrack()

    fun resume() = SensingSession.resumeTrack()

    fun finish() = SensingSession.finishTrack()

    fun reopen() = SensingSession.reopenTrack()

    fun discard() = SensingSession.discardTrack()

    /** Keeps the finished run as a habit route, then forgets the recording. */
    fun save(name: String) {
        val track = track.value?.takeIf { it.finished } ?: return
        val line = SensingSession.trackLine
        val route = RunRoute(
            name = name.trim().ifEmpty { defaultRunName(startedAt) },
            createdAt = startedAt,
            metres = track.metres,
            durationMs = track.activeBeforeMs,
            line = LineCodec.encode(line)
        )
        SensingSession.discardTrack()
        if (line.size >= 2) viewModelScope.launch { dao.insert(route) }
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
