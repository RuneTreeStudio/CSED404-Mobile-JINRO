package com.mobilecomputing.manual_data_logger.ui

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.data.cloud.CycleDownload
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import com.mobilecomputing.manual_data_logger.data.db.Crossing
import com.mobilecomputing.manual_data_logger.data.db.CrossingGeometry
import com.mobilecomputing.manual_data_logger.data.db.InferredGreen
import com.mobilecomputing.manual_data_logger.data.db.SignalStatus
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.data.location.LocationService
import com.mobilecomputing.manual_data_logger.data.sensor.CompassReading
import com.mobilecomputing.manual_data_logger.data.sensor.CompassService
import com.mobilecomputing.manual_data_logger.geo.destination
import com.mobilecomputing.manual_data_logger.geo.offsetMetres
import com.mobilecomputing.manual_data_logger.sensing.Fix
import com.mobilecomputing.manual_data_logger.routing.GeoPoint
import com.mobilecomputing.manual_data_logger.sensing.Candidate
import com.mobilecomputing.manual_data_logger.sensing.HeadingSource
import com.mobilecomputing.manual_data_logger.sensing.Mode
import com.mobilecomputing.manual_data_logger.sensing.SensingConfig
import com.mobilecomputing.manual_data_logger.sensing.SensingSession
import com.mobilecomputing.manual_data_logger.sensing.SensingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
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

    private var typingStartDatetime: Long? = null

    val heading: StateFlow<Float> = compassService.heading

    val compass: StateFlow<CompassReading?> = compassService.reading

    val sensing: StateFlow<SensingState> = SensingSession.state

    val crossings: StateFlow<List<Crossing>> = crossingDao.getAllFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lightLog: StateFlow<LightLog> = combine(
        dao.getAllLightsFlow(),
        crossingDao.getAllFlow(),
        dao.getAllPointsFlow(),
        dao.getAllInferredGreensFlow(),
        ::buildLightLog
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LightLog())

    /**
     * By crossing id, only from the cloud. Offline, those of the last download. Null if there never was one, and
     * while they load.
     */
    val cycles: StateFlow<Map<String, LightCycle>?> = CycleDownload.get(application).cycles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The lights with a cycle, whoever logged them. */
    val mapLights: StateFlow<List<MapLight>> = combine(lightLog, crossings, cycles, ::mapLights)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _lastEntry = MutableStateFlow<LastEntry?>(null)

    /** The light just recorded, until the user is sure of its crossing. */
    val lastEntry: StateFlow<LastEntry?> = _lastEntry.asStateFlow()

    // A light the map is missing, that the user adds: by tapping its crossing, or by drawing a new one.
    private val _lightToAdd = MutableStateFlow<EntryStep?>(null)
    val lightToAdd: StateFlow<EntryStep?> = _lightToAdd.asStateFlow()
    private var entryTimeout: Job? = null

    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

    init {
        compassService.start()
        viewModelScope.launch { seedCrossings() }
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

    fun pickCrossing(candidate: Candidate) {
        picked = sensing.value.fix?.let { candidate to it }
        SensingSession.pin(candidate)
    }

    /** The crossing the user picked and where they were, so a light recorded there goes to it even without a fresh fix. */
    private var picked: Pair<Candidate, Fix>? = null

    /** The user's pick while they stay next to it, otherwise what the session matched. */
    private fun recordedAt(state: SensingState, fresh: Boolean): Candidate? {
        val now = state.fix
        val pick = picked?.takeIf { (_, at) ->
            now != null && offsetMetres(at.latitude, at.longitude, now.latitude, now.longitude).length <=
                SensingConfig.WAIT_RADIUS_M + now.accuracy
        }
        if (pick == null) picked = null
        return pick?.first ?: state.matched?.takeIf { fresh }
    }

    /** Records that there is a signal where the user stands, adding the crossing if it is unknown. */
    fun confirmCrossingHere() {
        val state = sensing.value
        val known = (state.mode as? Mode.Unmapped)?.known
        if (known != null) {
            setHasSignal(known.crossing, true)
            return
        }
        val fix = state.fix ?: return
        // The direction the user came from is too rough to draw a new crossing with.
        val heading = state.heading?.takeIf { it.source != HeadingSource.APPROACH }
        if (heading == null) {
            _uiMessage.value = tr(
                "Hold the phone flat, facing the crossing, then try again.",
                "Tenez le téléphone à plat, face au passage, puis réessayez."
            )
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
            _uiMessage.value = tr("Crossing added.", "Passage ajouté.")
        }
    }

    fun startAddingLight() {
        _lightToAdd.value = EntryStep.Choosing
    }

    /** The user tapped the map to show the crossing of the light to add. */
    fun tapForLight(latitude: Double, longitude: Double, toleranceMetres: Double) {
        when (val tap = entryTapAt(latitude, longitude, toleranceMetres, sensing.value.fix, crossings.value)) {
            is EntryTap.Found -> {
                if (tap.crossing.signal == SignalStatus.CONFIRMED || tap.crossing.signal == SignalStatus.TAGGED) {
                    _uiMessage.value = tr("This crossing already has a light.", "Ce passage a déjà un feu.")
                } else {
                    setHasSignal(tap.crossing, true)
                    _uiMessage.value = tr("Light added.", "Feu ajouté.")
                    _lightToAdd.value = null
                }
            }
            EntryTap.TooFar -> _uiMessage.value = EntryProblem.TOO_FAR.text()
            EntryTap.Nothing -> Unit
        }
    }

    /** No crossing on the map: a new one, from where the user stands and faces, to be placed by its ends. */
    fun drawLight() {
        val fix = sensing.value.fix ?: return run { _uiMessage.value = positionUnknown() }
        val declination = declinationAt(fix.latitude, fix.longitude)
        val heading = shownHeading(sensing.value.heading, compass.value, declination)?.degrees ?: 0.0
        _lightToAdd.value = draftCrossing(fix.latitude, fix.longitude, heading)
    }

    fun moveLightEnd(end: Int, latitude: Double, longitude: Double) {
        val draft = _lightToAdd.value as? EntryStep.Drawing ?: return
        val moved = GeoPoint(latitude, longitude)
        _lightToAdd.value = if (end == 0) draft.copy(a = moved) else draft.copy(b = moved)
    }

    fun confirmLight() {
        val draft = _lightToAdd.value as? EntryStep.Drawing ?: return
        draft.problem()?.let { _uiMessage.value = it.text(); return }
        val crossing = Crossing(
            id = "local:${UUID.randomUUID()}",
            latA = draft.a.lat,
            lonA = draft.a.lon,
            latB = draft.b.lat,
            lonB = draft.b.lon,
            signal = SignalStatus.CONFIRMED,
            geometry = CrossingGeometry.USER
        )
        _lightToAdd.value = null
        viewModelScope.launch {
            crossingDao.insertMissing(listOf(crossing))
            _uiMessage.value = tr("Crossing and light added.", "Passage et feu ajoutés.")
        }
    }

    /** From drawing back to choosing, from choosing to nothing. */
    fun backFromAddingLight() {
        _lightToAdd.value = if (_lightToAdd.value is EntryStep.Drawing) EntryStep.Choosing else null
    }

    /** The user's answer about a light the map is unsure of. */
    fun setHasSignal(crossing: Crossing, hasSignal: Boolean) {
        viewModelScope.launch {
            crossingDao.setSignal(crossing.id, if (hasSignal) SignalStatus.CONFIRMED else SignalStatus.NONE)
        }
    }

    fun onNumberClicked(digit: String) {
        if (typingStartDatetime == null) {
            typingStartDatetime = GpsClock.nowMs()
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
        val timestamp = typingStartDatetime ?: GpsClock.nowMs()
        val currentHeading = heading.value
        val counter = _counterValue.value.ifEmpty { null }
        val fix = sensing.value.fix?.takeIf {
            SystemClock.elapsedRealtime() - it.elapsedMs <= SensingConfig.FIX_MAX_AGE_MS
        }
        val match = recordedAt(sensing.value, fresh = fix != null)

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

            val crossing = crossings.value.find { it.id == point.crossingId }
            val (id, lightNumber) = database.savePoint(point)
            show(
                LastEntry(
                    point = point.copy(id = id),
                    crossing = crossing,
                    lightNumber = lightNumber,
                    previousSignal = crossing?.signal,
                    step = if (crossing == null) EntryStep.Choosing else EntryStep.Saved,
                    blink = 1
                )
            )
            onComplete()
        }
    }

    /** To give the last light recorded another crossing. */
    fun changeEntryCrossing() = update { it.copy(step = EntryStep.Choosing, problem = null) }

    /** The user tapped the map while choosing the crossing of the last light. */
    fun tapForEntry(latitude: Double, longitude: Double, toleranceMetres: Double) {
        when (val tap = entryTapAt(latitude, longitude, toleranceMetres, sensing.value.fix, crossings.value)) {
            is EntryTap.Found -> assignEntry(tap.crossing)
            EntryTap.TooFar -> update { it.copy(problem = EntryProblem.TOO_FAR) }
            EntryTap.Nothing -> Unit // a tap beside the crossings, or a slip
        }
    }

    /** A new crossing, from where the light was recorded and where the user faces, to be placed by its ends. */
    fun drawEntryCrossing() {
        val point = _lastEntry.value?.point ?: return
        val declination = declinationAt(point.latitude, point.longitude)
        val heading = shownHeading(sensing.value.heading, compass.value, declination)?.degrees ?: 0.0
        update { it.copy(step = draftCrossing(point.latitude, point.longitude, heading), problem = null) }
    }

    /** @param end 0 for the first end of the new crossing, 1 for the other */
    fun moveDraftEnd(end: Int, latitude: Double, longitude: Double) = update {
        val draft = it.step as? EntryStep.Drawing ?: return@update it
        val moved = GeoPoint(latitude, longitude)
        it.copy(step = if (end == 0) draft.copy(a = moved) else draft.copy(b = moved), problem = null)
    }

    fun confirmDraft() {
        val draft = _lastEntry.value?.step as? EntryStep.Drawing ?: return
        draft.problem()?.let { problem -> return update { it.copy(problem = problem) } }
        val crossing = Crossing(
            id = "local:${UUID.randomUUID()}",
            latA = draft.a.lat,
            lonA = draft.a.lon,
            latB = draft.b.lat,
            lonB = draft.b.lon,
            signal = SignalStatus.CONFIRMED,
            geometry = CrossingGeometry.USER
        )
        viewModelScope.launch {
            crossingDao.insertMissing(listOf(crossing))
            assignEntry(crossing)
        }
    }

    /** One step back: from a new crossing to choosing, from choosing to the crossing the light had. */
    fun backFromEntry() {
        val entry = _lastEntry.value ?: return
        when {
            entry.step is EntryStep.Drawing -> update { it.copy(step = EntryStep.Choosing, problem = null) }
            entry.step == EntryStep.Choosing && entry.crossing != null -> show(entry.copy(step = EntryStep.Saved, problem = null))
            else -> dismissEntry() // it stays without a crossing, to be given one from the list
        }
    }

    fun dismissEntry() {
        entryTimeout?.cancel()
        _lastEntry.value = null
    }

    private fun assignEntry(crossing: Crossing) {
        val entry = _lastEntry.value ?: return
        viewModelScope.launch {
            val (_, lightNumber) = database.savePoint(entry.point.assignedTo(crossing))
            // Saving there had confirmed the old crossing: a wrong match must not leave it so.
            val old = entry.crossing
            if (old != null && old.id != crossing.id && entry.previousSignal != null && dao.countPointsAt(old.id) == 0) {
                crossingDao.setSignal(old.id, entry.previousSignal)
            }
            show(
                entry.copy(
                    point = entry.point.assignedTo(crossing),
                    crossing = crossing,
                    lightNumber = lightNumber,
                    previousSignal = if (old?.id == crossing.id) entry.previousSignal else crossing.signal,
                    step = EntryStep.Saved,
                    blink = entry.blink + 1,
                    problem = null
                )
            )
        }
    }

    /** Shows [entry]. Once its crossing is chosen, it goes away by itself. */
    private fun show(entry: LastEntry) {
        entryTimeout?.cancel()
        _lastEntry.value = entry
        if (entry.step == EntryStep.Saved) {
            entryTimeout = viewModelScope.launch {
                delay(ENTRY_SHOWN_MS)
                if (_lastEntry.value?.step == EntryStep.Saved) _lastEntry.value = null
            }
        }
    }

    private fun update(edit: (LastEntry) -> LastEntry) {
        val entry = _lastEntry.value ?: return
        entryTimeout?.cancel()
        _lastEntry.value = edit(entry)
    }

    fun deletePoint(point: TrafficLightPoint) {
        viewModelScope.launch {
            dao.deletePoint(point)
        }
    }

    fun deleteInferredGreen(green: InferredGreen) {
        viewModelScope.launch {
            dao.deleteInferredGreen(green)
        }
    }

    /** Lights keep their number. */
    fun deleteAllEntries() {
        viewModelScope.launch {
            dao.deleteAllPoints()
            dao.deleteAllInferredGreens()
        }
    }

    fun assignPoint(point: TrafficLightPoint, crossing: Crossing) {
        viewModelScope.launch {
            database.savePoint(point.assignedTo(crossing))
        }
    }

    fun clearUiMessage() {
        _uiMessage.value = null
    }

    private companion object {
        const val ENTRY_SHOWN_MS = 10_000L
    }

    override fun onCleared() {
        super.onCleared()
        compassService.stop()
    }
}
