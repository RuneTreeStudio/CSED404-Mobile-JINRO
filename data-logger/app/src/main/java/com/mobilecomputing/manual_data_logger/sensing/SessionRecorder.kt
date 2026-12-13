package com.mobilecomputing.manual_data_logger.sensing

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Writes a session's raw samples to `Android/data/<app>/files/sessions/`, for tuning
 * [SensingConfig] against real walks. Debug builds only: the file is a full location trace.
 */
class SessionRecorder(context: Context, scope: CoroutineScope) {
    private val lines = Channel<String>(Channel.UNLIMITED)

    init {
        val file = context.getExternalFilesDir("sessions")
            ?.let { File(it, "session-${System.currentTimeMillis()}.csv") }
        scope.launch(Dispatchers.IO) {
            if (file == null) {
                for (line in lines) Unit // no storage: discard
            } else {
                file.bufferedWriter().use { out ->
                    out.appendLine("# fix,elapsedMs,wallMs,lat,lon,accuracy,speed,course,courseAccuracy,tier,motion,mode")
                    out.appendLine("# compass,elapsedMs,magneticHeading,tilt")
                    out.appendLine("# accel,elapsedMs,magnitude")
                    for (line in lines) out.appendLine(line)
                }
            }
        }
    }

    fun fix(fix: Fix, state: SensingState) = write(
        "fix", fix.elapsedMs, System.currentTimeMillis(), fix.latitude, fix.longitude, fix.accuracy,
        fix.speed ?: "", fix.course ?: "", fix.courseAccuracy ?: "",
        state.tier, state.motion, state.mode::class.simpleName
    )

    fun compass(elapsedMs: Long, heading: Float, tilt: Float) = write("compass", elapsedMs, heading, tilt)

    fun accelerometer(elapsedMs: Long, magnitude: Float) = write("accel", elapsedMs, magnitude)

    /** Lets the writer finish and close the file. */
    fun close() {
        lines.close()
    }

    private fun write(vararg fields: Any?) {
        lines.trySend(fields.joinToString(","))
    }
}
