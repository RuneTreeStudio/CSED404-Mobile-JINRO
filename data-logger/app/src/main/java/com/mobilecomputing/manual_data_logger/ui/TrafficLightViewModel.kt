package com.mobilecomputing.manual_data_logger.ui

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingGeometry
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import com.mobilecomputing.manual_data_logger.data.location.LocationService
import com.mobilecomputing.manual_data_logger.data.sensor.CompassService
import com.mobilecomputing.manual_data_logger.sensing.Candidate
import com.mobilecomputing.manual_data_logger.sensing.HeadingSource
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.SensingConfig
import com.mobilecomputing.manual_data_logger.sensing.SensingSession
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import com.mobilecomputing.manual_data_logger.sensing.destination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

class TrafficLightViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)
    private val dao = database.trafficLightDao()
    private val crossingDao = database.crossingDao()
    private val locationService = LocationService(application)
    private val compassService = CompassService(application)

    private val _counterValue = MutableStateFlow("")
    val counterValue: StateFlow<String> = _counterValue.asStateFlow()

    private val _points = MutableStateFlow<List<TrafficLightPoint>>(emptyList())
    val points: StateFlow<List<TrafficLightPoint>> = _points.asStateFlow()

    private var typingStartDatetime: Long? = null

    val heading: StateFlow<Float> = compassService.heading

    val sensing: StateFlow<SensingState> = SensingSession.state

    val crossings: StateFlow<List<Crossing>> = crossingDao.getAllFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

    init {
        compassService.start()
        viewModelScope.launch { seedCrossings() }
        viewModelScope.launch {
            dao.getAllPointsFlow().collect { list ->
                _points.value = list
            }
        }
    }

    /** Runs on every start, so an app update can bring new crossings. */
    private suspend fun seedCrossings() {
        try {
            val crossings = withContext(Dispatchers.IO) {
                getApplication<Application>().assets.open("pohang_crossings.tsv")
                    .bufferedReader().useLines { Crossing.parseTsv(it) }
            }
            crossingDao.insertMissing(crossings)
        } catch (e: IOException) {
            Log.e("TrafficLightViewModel", "Cannot load the crossings", e)
        }
    }

    fun startSensing() = SensingSession.start(getApplication())

    fun stopSensing() = SensingSession.stop(getApplication())

    fun setSensingWatched(watched: Boolean) = SensingSession.setWatched(watched)

    fun pickCrossing(candidate: Candidate) = SensingSession.pin(candidate)

    /** Records that there is a signal where the user stands, adding the crossing if it is unknown. */
    fun confirmCrossingHere() {
        val state = sensing.value
        val known = (state.mode as? Mode.Unmapped)?.known
        if (known != null) {
            viewModelScope.launch { crossingDao.confirmSignal(known.crossing.id) }
            return
        }
        val fix = state.fix ?: return
        // The direction the user came from is too rough to draw a new crossing with.
        val heading = state.heading?.takeIf { it.source != HeadingSource.APPROACH }
        if (heading == null) {
            _uiMessage.value = "Tenez le téléphone à plat, face au passage, puis réessayez."
            return
        }
        val (latB, lonB) = destination(
            fix.latitude, fix.longitude, heading.degrees, SensingConfig.USER_CROSSING_LENGTH_M
        )
        val crossing = Crossing(
            id = "local:${UUID.randomUUID()}",
            latA = fix.latitude,
            lonA = fix.longitude,
            latB = latB,
            lonB = lonB,
            signal = SignalStatus.CONFIRMED,
            geometry = CrossingGeometry.USER
        )
        viewModelScope.launch {
            crossingDao.insertMissing(listOf(crossing))
            _uiMessage.value = "Passage ajouté."
        }
    }

    fun onNumberClicked(digit: String) {
        if (typingStartDatetime == null) {
            typingStartDatetime = System.currentTimeMillis()
        }
        if (_counterValue.value.length < 4) {
            _counterValue.value += digit
        }
    }

    fun onBackspaceClicked() {
        val current = _counterValue.value
        if (current.isNotEmpty()) {
            _counterValue.value = current.dropLast(1)
        }
        if (_counterValue.value.isEmpty()) {
            typingStartDatetime = null
        }
    }

    fun onClearClicked() {
        _counterValue.value = ""
        typingStartDatetime = null
    }

    fun submitPoint(isRed: Boolean, onComplete: () -> Unit = {}) {
        // Everything describes the moment of the press, so read it before waiting for a location.
        val timestamp = typingStartDatetime ?: System.currentTimeMillis()
        val currentHeading = heading.value
        val counter = _counterValue.value.ifEmpty { null }
        val fix = sensing.value.fix?.takeIf {
            SystemClock.elapsedRealtime() - it.elapsedMs <= SensingConfig.FIX_MAX_AGE_MS
        }
        val match = if (fix != null) sensing.value.matched else null

        // Reset state
        _counterValue.value = ""
        typingStartDatetime = null

        viewModelScope.launch {
            val location = if (fix == null) locationService.getCurrentLocation() else null

            val point = TrafficLightPoint(
                latitude = fix?.latitude ?: location?.latitude ?: 0.0,
                longitude = fix?.longitude ?: location?.longitude ?: 0.0,
                orientation = currentHeading,
                datetime = timestamp,
                counterValue = counter,
                isRed = isRed,
                crossingId = match?.crossing?.id,
                crossingDirection = match?.direction,
                matchConfidence = match?.confidence?.toFloat(),
                locationAccuracy = fix?.accuracy ?: location?.takeIf { it.hasAccuracy() }?.accuracy
            )

            dao.insertPoint(point)
            match?.let { crossingDao.confirmSignal(it.crossing.id) }

            val color = if (isRed) "Feu Rouge" else "Feu Vert"
            val link = if (match != null) " (passage identifié)" else ""
            _uiMessage.value = "$color enregistré avec succès !$link"
            onComplete()
        }
    }

    fun deletePoint(point: TrafficLightPoint) {
        viewModelScope.launch {
            dao.deletePoint(point)
        }
    }

    fun deleteAllPoints() {
        viewModelScope.launch {
            dao.deleteAllPoints()
        }
    }

    fun clearUiMessage() {
        _uiMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        compassService.stop()
    }
}
