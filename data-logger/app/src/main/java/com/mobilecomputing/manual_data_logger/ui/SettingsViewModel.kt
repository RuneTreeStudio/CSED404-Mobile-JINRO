package com.mobilecomputing.manual_data_logger.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobilecomputing.manual_data_logger.data.cloud.CloudSync
import com.mobilecomputing.manual_data_logger.data.cloud.CycleDownload
import com.mobilecomputing.manual_data_logger.data.cloud.LastSync
import com.mobilecomputing.manual_data_logger.data.cloud.Latest
import com.mobilecomputing.manual_data_logger.data.cloud.PendingEvent
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CloudAction { DOWNLOAD, SEND, ESTIMATE, CHECK }

/** The settings tab: the exchanges with the cloud, and the rows that have not been uploaded yet. */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)
    private val dao = database.trafficLightDao()
    private val cloud = CloudSync.create(application, database)
    private val download = CycleDownload.get(application)

    /** False in a build without CLOUD_URL / CLOUD_API_KEY (local.properties). */
    val configured: Boolean = cloud != null

    val pending: StateFlow<List<PendingEvent>> = (cloud?.pending() ?: flowOf(emptyList()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lastSync: StateFlow<LastSync?> = (cloud?.store?.lastSync ?: flowOf(null))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _deviceId = MutableStateFlow<String?>(null)
    val deviceId: StateFlow<String?> = _deviceId.asStateFlow()

    private sealed interface Check {
        data object InProgress : Check
        data object Failed : Check
        data class Answered(val latest: Latest) : Check
    }

    private val check = MutableStateFlow<Check>(Check.InProgress)

    /** Follows the downloads too, also those made elsewhere in the app. */
    val freshness: StateFlow<Freshness> = combine(check, download.computedAt, ::freshness)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Freshness.Checking)

    /** One at a time. Null when nothing runs. */
    private val _running = MutableStateFlow<CloudAction?>(null)
    val running: StateFlow<CloudAction?> = _running.asStateFlow()

    private val _report = MutableStateFlow<Report?>(null)
    val report: StateFlow<Report?> = _report.asStateFlow()

    init {
        cloud?.let { sync -> viewModelScope.launch { _deviceId.value = sync.store.deviceId() } }
    }

    fun start(action: CloudAction) {
        val sync = cloud ?: return
        if (_running.value != null) return
        _running.value = action
        viewModelScope.launch {
            try {
                val startedMs = SystemClock.elapsedRealtime()
                fun tookMs() = SystemClock.elapsedRealtime() - startedMs
                _report.value = when (action) {
                    CloudAction.DOWNLOAD -> downloadReport(download.download(), tookMs())
                    CloudAction.SEND -> sendReport(sync.syncNow(), tookMs())
                    CloudAction.ESTIMATE -> estimationReport(sync.estimation().run())
                    CloudAction.CHECK -> {
                        val answer = askLatest(sync)
                        checkReport(freshness(answer, download.currentComputedAt()), tookMs())
                    }
                }
                if (action == CloudAction.DOWNLOAD || action == CloudAction.ESTIMATE) askLatest(sync)
            } finally {
                _running.value = null
            }
        }
    }

    /** When the screen opens, without a popup. */
    fun refresh() {
        val sync = cloud ?: return
        viewModelScope.launch { askLatest(sync) }
    }

    fun closeReport() {
        _report.value = null
    }

    private suspend fun askLatest(sync: CloudSync): Check {
        val answer = try {
            Check.Answered(withContext(Dispatchers.IO) { sync.api.getLatest() })
        } catch (_: IOException) {
            Check.Failed
        }
        check.value = answer
        return answer
    }

    private fun freshness(check: Check, downloadedAt: Long?): Freshness = when (check) {
        Check.InProgress -> Freshness.Checking
        Check.Failed -> Freshness.Unknown
        is Check.Answered -> Freshness.Known(check.latest, downloadedAt)
    }

    fun setLanguage(language: Language) = LanguagePrefs.save(getApplication(), language)

    /** Deletes the row from the phone for good. It was not uploaded, so the cloud never sees it. */
    fun delete(item: PendingEvent) {
        viewModelScope.launch {
            item.point?.let { dao.deletePoint(it) }
            item.green?.let { dao.deleteInferredGreen(it) }
        }
    }
}
