package com.mobilecomputing.manual_data_logger.sensing

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.routing.GeoPoint
import com.mobilecomputing.manual_data_logger.routing.RunTrace
import com.mobilecomputing.manual_data_logger.routing.TrackRecorder
import com.mobilecomputing.manual_data_logger.routing.TrackState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The current sensing session, shared by [SensingService] and the UI. Use from the main thread. */
object SensingSession {
    private val _state = MutableStateFlow(SensingState())
    val state: StateFlow<SensingState> = _state.asStateFlow()

    /** True while the live map is on screen. GPS then runs at full rate in every [Tier]. */
    internal val watched = MutableStateFlow(false)

    private var engine: SensingEngine? = null

    private var recorder: TrackRecorder? = null
    private var trackFinished = false
    private val _track = MutableStateFlow<TrackState?>(null)

    /**
     * The run being recorded, or recorded and not saved yet; null otherwise. It is kept here rather than by a screen,
     * so that it goes on as long as the service, whatever happens to the activity.
     */
    val track: StateFlow<TrackState?> = _track.asStateFlow()

    /** When the run started, by the clock compared with the lights. */
    var trackStartedAt = 0L
        private set

    /** The whole run, for saving it. */
    val trackLine: List<GeoPoint> get() = recorder?.line.orEmpty()

    /** The run in time, for its pace. */
    val trackTrace: RunTrace? get() = recorder?.trace(SystemClock.elapsedRealtime())

    /** A route being followed, recorded for its pace only: it is not [track], and nothing of it is shown meanwhile. */
    private var routeRecorder: TrackRecorder? = null

    private val _fastGps = MutableStateFlow(false)

    /** True while a run is recorded, or a route followed: GPS then gives a position every second, screen off too. */
    internal val fastGps: StateFlow<Boolean> = _fastGps.asStateFlow()

    /** Needs fine location permission and a visible app, or Android refuses the service. */
    fun start(context: Context) {
        ContextCompat.startForegroundService(context, Intent(context, SensingService::class.java))
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, SensingService::class.java))
    }

    fun setWatched(value: Boolean) {
        watched.value = value
    }

    /** The user picked the crossing they are at. */
    fun pin(candidate: Candidate) {
        engine?.let {
            it.pin(candidate)
            publish(it.state)
        }
    }

    /** Positions come from the session, which must be running, or about to. */
    fun startTrack() {
        recorder = TrackRecorder(SystemClock.elapsedRealtime())
        trackFinished = false
        trackStartedAt = GpsClock.nowMs()
        publishTrack()
    }

    fun pauseTrack() {
        if (trackFinished) return
        recorder?.pause(SystemClock.elapsedRealtime())
        publishTrack()
    }

    fun resumeTrack() {
        if (trackFinished) return
        recorder?.resume(SystemClock.elapsedRealtime())
        publishTrack()
    }

    /** Kept until it is saved or discarded. */
    fun finishTrack() {
        recorder?.pause(SystemClock.elapsedRealtime())
        trackFinished = true
        publishTrack()
    }

    /** Back to a run finished by mistake. The time and way in between are not counted. */
    fun reopenTrack() {
        val recorder = recorder ?: return
        trackFinished = false
        recorder.resume(SystemClock.elapsedRealtime())
        publishTrack()
    }

    fun discardTrack() {
        recorder = null
        trackFinished = false
        _track.value = null
        updateFastGps()
    }

    /** Starts recording a route the user follows, from the countdown to the best moment to leave, if there is one. */
    fun startRouteRun() {
        routeRecorder = TrackRecorder(SystemClock.elapsedRealtime())
        updateFastGps()
    }

    fun pauseRouteRun() {
        routeRecorder?.pause(SystemClock.elapsedRealtime())
        updateFastGps()
    }

    fun resumeRouteRun() {
        routeRecorder?.resume(SystemClock.elapsedRealtime())
        updateFastGps()
    }

    /** The runner of the route waits for the best moment to leave. */
    fun waitToLeave() {
        routeRecorder?.waitToLeave(SystemClock.elapsedRealtime())
    }

    fun setOff() {
        routeRecorder?.setOff(SystemClock.elapsedRealtime())
    }

    /** The route followed in time, or null if none was. */
    fun finishRouteRun(): RunTrace? {
        val recorder = routeRecorder ?: return null
        val nowMs = SystemClock.elapsedRealtime()
        recorder.pause(nowMs)
        routeRecorder = null
        updateFastGps()
        return recorder.trace(nowMs)
    }

    internal fun onFix(fix: Fix) {
        val place = GeoPoint(fix.latitude, fix.longitude)
        val speed = fix.speed?.toDouble()
        routeRecorder?.onFix(fix.elapsedMs, place, fix.accuracy.toDouble(), speed)
        val recorder = recorder?.takeIf { !trackFinished } ?: return
        recorder.onFix(fix.elapsedMs, place, fix.accuracy.toDouble(), speed)
        publishTrack()
    }

    private fun publishTrack() {
        _track.value = recorder?.state(trackFinished)
        updateFastGps()
    }

    private fun updateFastGps() {
        _fastGps.value = _track.value?.recording == true || routeRecorder?.paused == false
    }

    internal fun attach(engine: SensingEngine) {
        this.engine = engine
        publish(engine.state)
    }

    internal fun publish(state: SensingState) {
        _state.value = state
    }

    /** A run still recorded ends with the session, and can still be saved. */
    internal fun detach() {
        engine = null
        _state.value = SensingState()
        if (recorder != null && !trackFinished) finishTrack()
    }
}
