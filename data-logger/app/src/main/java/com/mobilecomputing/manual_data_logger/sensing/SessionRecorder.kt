package com.mobilecomputing.manual_data_logger.sensing

import android.content.Context
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.data.sensor.PhoneYaw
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
    private var lastAccelMs = 0L

    init {
        val file = context.getExternalFilesDir("sessions")
            ?.let { File(it, "session-${System.currentTimeMillis()}.csv") }
        scope.launch(Dispatchers.IO) {
            if (file == null) {
                for (line in lines) Unit // no storage: discard
            } else {
                file.bufferedWriter().use { out ->
                    out.appendLine("# fix,elapsedMs,wallMs,lat,lon,accuracy,speed,course,courseAccuracy,tier,motion,mode,gpsMs")
                    out.appendLine("# compass,elapsedMs,magneticHeading,tilt,yaw,gyroYaw,heldToRead")
                    out.appendLine("# accel,elapsedMs,magnitude,x,y,z")
                    out.appendLine("# rotation,elapsedMs,x,y,z,w")
                    out.appendLine("# screen,elapsedMs,on")
                    for (line in lines) out.appendLine(line)
                }
            }
        }
    }

    fun fix(fix: Fix, state: SensingState) = write(
        "fix", fix.elapsedMs, System.currentTimeMillis(), fix.latitude, fix.longitude, fix.accuracy,
        fix.speed ?: "", fix.course ?: "", fix.courseAccuracy ?: "",
        state.tier, state.motion, state.mode::class.simpleName, GpsClock.gpsMs() ?: ""
    )

    fun compass(elapsedMs: Long, heading: Float, tilt: Float, yaw: PhoneYaw?) = write(
        "compass", elapsedMs, heading, tilt,
        yaw?.compass ?: "", yaw?.gyro ?: "", if (yaw?.heldToRead == true) 1 else 0
    )

    fun accelerometer(elapsedMs: Long, magnitude: Float, x: Float, y: Float, z: Float) {
        if (elapsedMs - lastAccelMs < ACCEL_SPACING_MS) return // other apps can make the sensor much faster
        lastAccelMs = elapsedMs
        write("accel", elapsedMs, magnitude, x, y, z)
    }

    /** How the phone is turned, as a unit quaternion. */
    fun rotation(elapsedMs: Long, vector: FloatArray) =
        write("rotation", elapsedMs, *vector.take(4).toTypedArray())

    fun screen(elapsedMs: Long, on: Boolean) = write("screen", elapsedMs, if (on) 1 else 0)

    /** Lets the writer finish and close the file. */
    fun close() {
        lines.close()
    }

    private fun write(vararg fields: Any?) {
        lines.trySend(fields.joinToString(","))
    }

    private companion object {
        const val ACCEL_SPACING_MS = 18L
    }
}
