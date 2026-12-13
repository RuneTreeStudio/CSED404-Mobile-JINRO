package com.mobilecomputing.manual_data_logger.sensing

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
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

    internal fun attach(engine: SensingEngine) {
        this.engine = engine
        publish(engine.state)
    }

    internal fun publish(state: SensingState) {
        _state.value = state
    }

    internal fun detach() {
        engine = null
        _state.value = SensingState()
    }
}
