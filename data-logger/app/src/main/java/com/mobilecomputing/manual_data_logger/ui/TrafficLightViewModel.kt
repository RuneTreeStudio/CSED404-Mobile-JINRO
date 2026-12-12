package com.mobilecomputing.manual_data_logger.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import com.mobilecomputing.manual_data_logger.data.db.TrafficLightPoint
import com.mobilecomputing.manual_data_logger.data.location.LocationService
import com.mobilecomputing.manual_data_logger.data.sensor.CompassService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class TrafficLightViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)
    private val dao = database.trafficLightDao()
    private val locationService = LocationService(application)
    private val compassService = CompassService(application)

    private val _counterValue = MutableStateFlow("")
    val counterValue: StateFlow<String> = _counterValue.asStateFlow()

    private val _points = MutableStateFlow<List<TrafficLightPoint>>(emptyList())
    val points: StateFlow<List<TrafficLightPoint>> = _points.asStateFlow()

    private var typingStartDatetime: Long? = null

    val heading: StateFlow<Float> = compassService.heading

    private val _uiMessage = MutableStateFlow<String?>(null)
    val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

    init {
        compassService.start()
        viewModelScope.launch {
            dao.getAllPointsFlow().collect { list ->
                _points.value = list
            }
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
        viewModelScope.launch {
            val location = locationService.getCurrentLocation()
            val currentHeading = heading.value
            val timestamp = typingStartDatetime ?: System.currentTimeMillis()

            val point = TrafficLightPoint(
                latitude = location?.latitude ?: 0.0,
                longitude = location?.longitude ?: 0.0,
                orientation = currentHeading,
                datetime = timestamp,
                counterValue = _counterValue.value.ifEmpty { null },
                isRed = isRed
            )

            dao.insertPoint(point)

            // Reset state
            _counterValue.value = ""
            typingStartDatetime = null

            val message = if (isRed) "Feu Rouge enregistré avec succès !" else "Feu Vert enregistré avec succès !"
            _uiMessage.value = message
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
