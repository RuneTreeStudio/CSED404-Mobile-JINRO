package com.mobilecomputing.manual_data_logger.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobilecomputing.manual_data_logger.data.cloud.CloudSync
import com.mobilecomputing.manual_data_logger.data.cloud.CycleDownload
import com.mobilecomputing.manual_data_logger.data.cloud.LastSync
import com.mobilecomputing.manual_data_logger.data.cloud.PendingEvent
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The settings tab: the cloud upload, and the rows that have not been uploaded yet. */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getDatabase(application)
    private val dao = database.trafficLightDao()
    private val cloud = CloudSync.create(application, database)

    /** False in a build without CLOUD_URL / CLOUD_API_KEY (local.properties). */
    val configured: Boolean = cloud != null

    val pending: StateFlow<List<PendingEvent>> = (cloud?.pending() ?: flowOf(emptyList()))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lastSync: StateFlow<LastSync?> = (cloud?.store?.lastSync ?: flowOf(null))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _deviceId = MutableStateFlow<String?>(null)
    val deviceId: StateFlow<String?> = _deviceId.asStateFlow()

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        cloud?.let { sync -> viewModelScope.launch { _deviceId.value = sync.store.deviceId() } }
    }

    fun sendNow() {
        val sync = cloud ?: return
        if (_sending.value) return
        viewModelScope.launch {
            _sending.value = true
            _message.value = null
            val sent = when (val r = sync.syncNow()) {
                is CloudSync.Result.Ok -> when {
                    r.sent == 0 && r.rejected == 0 -> "Rien à envoyer."
                    r.rejected > 0 -> "${r.sent} envoyé(s), ${r.rejected} refusé(s) par le serveur."
                    else -> "${r.sent} événement(s) envoyé(s)."
                }
                is CloudSync.Result.ClockSkew ->
                    "Envoi refusé : l'horloge du téléphone est décalée de ${abs(r.skewMs) / 1000} s. " +
                        "Activez l'heure automatique dans les réglages du téléphone."
                is CloudSync.Result.Offline -> "Échec : pas de connexion ou serveur injoignable (${r.reason})."
                is CloudSync.Result.Busy -> "Un envoi est déjà en cours."
            }
            val received = CycleDownload.get(getApplication()).download().fold(
                { "Cycles reçus pour $it feu(x)." },
                { "Cycles non reçus (${it.message})." }
            )
            _message.value = "$sent\n$received"
            _sending.value = false
        }
    }

    /** Deletes the row from the phone for good. It was not uploaded, so the cloud never sees it. */
    fun delete(item: PendingEvent) {
        viewModelScope.launch {
            item.point?.let { dao.deletePoint(it) }
            item.green?.let { dao.deleteInferredGreen(it) }
        }
    }
}
