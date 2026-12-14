package com.mobilecomputing.manual_data_logger.data.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.mobilecomputing.manual_data_logger.sensing.Vec
import com.mobilecomputing.manual_data_logger.sensing.isHeldToRead
import com.mobilecomputing.manual_data_logger.sensing.phoneDirection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * @property magneticHeading where the top of the phone points. Meaningless once it is upright.
 * @property tilt degrees between the phone's long side and the horizon: 0 flat, 90 upright
 */
data class CompassReading(val magneticHeading: Float, val tilt: Float)

/**
 * How the phone is turned, in any position. See [phoneDirection].
 *
 * @property compass its direction in degrees from magnetic north
 * @property gyro the same from the gyroscope, from anywhere. Null if the phone has none.
 * @property heldToRead see [isHeldToRead]
 */
data class PhoneYaw(val compass: Float, val gyro: Float?, val heldToRead: Boolean)

/** @param tracksYaw to call [takeYaw], at least every few seconds */
class CompassService(context: Context, private val tracksYaw: Boolean = false) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val rotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gyroRotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

    private val _heading = MutableStateFlow(0f)
    val heading: StateFlow<Float> = _heading.asStateFlow()

    /** Null until the sensor reports, unlike [heading], which starts at 0. */
    private val _reading = MutableStateFlow<CompassReading?>(null)
    val reading: StateFlow<CompassReading?> = _reading.asStateFlow()

    private val gravity = FloatArray(3)
    private val geomagnetic = FloatArray(3)
    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    // Since the last [takeYaw]
    private val directions = mutableListOf<Vec>()
    private val gyroDirections = mutableListOf<Vec>()
    private var heldToRead = 0

    /** Called with each raw rotation vector. */
    var onRotation: ((FloatArray) -> Unit)? = null

    private val hasRotationVector: Boolean = rotationVector != null
    private val hasAccelerometer: Boolean = accelerometer != null
    private val hasMagnetometer: Boolean = magnetometer != null

    fun start() {
        if (tracksYaw && gyroRotationVector != null) {
            sensorManager.registerListener(this, gyroRotationVector, SensorManager.SENSOR_DELAY_UI)
        }
        if (hasRotationVector) {
            sensorManager.registerListener(this, rotationVector, SensorManager.SENSOR_DELAY_UI)
        } else {
            if (hasAccelerometer) {
                sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI)
            }
            if (hasMagnetometer) {
                sensorManager.registerListener(this, magnetometer, SensorManager.SENSOR_DELAY_UI)
            }
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        _reading.value = null
        clearYaw()
    }

    private fun clearYaw() {
        directions.clear()
        gyroDirections.clear()
        heldToRead = 0
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            onRotation?.invoke(event.values)
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            updateOrientation()
        } else if (event.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR) {
            val rotation = FloatArray(9)
            SensorManager.getRotationMatrixFromVector(rotation, event.values)
            gyroDirections += phoneDirection(rotation)
        } else if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            System.arraycopy(event.values, 0, gravity, 0, event.values.size)
            calculateOrientation()
        } else if (event.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(event.values, 0, geomagnetic, 0, event.values.size)
            calculateOrientation()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Not needed
    }

    private fun calculateOrientation() {
        val success = SensorManager.getRotationMatrix(
            rotationMatrix,
            null,
            gravity,
            geomagnetic
        )
        if (success) {
            updateOrientation()
        }
    }

    /**
     * How the phone was turned since the last call, or null without a new reading. Averaged, since each
     * step swings a phone in a pocket.
     */
    fun takeYaw(): PhoneYaw? {
        val compass = mean(directions) ?: return null
        return PhoneYaw(compass, mean(gyroDirections), heldToRead * 2 > directions.size).also { clearYaw() }
    }

    private fun mean(directions: List<Vec>): Float? {
        val some = directions.filter { it.length > 0 }.ifEmpty { return null }
        return Vec(some.sumOf { it.x / it.length }, some.sumOf { it.y / it.length }).bearing.toFloat()
    }

    private fun updateOrientation() {
        if (tracksYaw) {
            directions += phoneDirection(rotationMatrix)
            if (isHeldToRead(rotationMatrix)) heldToRead++
        }
        SensorManager.getOrientation(rotationMatrix, orientationAngles)
        val azimuthRad = orientationAngles[0]
        var azimuthDeg = Math.toDegrees(azimuthRad.toDouble()).toFloat()
        azimuthDeg = (azimuthDeg + 360) % 360
        _heading.value = azimuthDeg
        _reading.value = CompassReading(
            magneticHeading = azimuthDeg,
            tilt = abs(Math.toDegrees(orientationAngles[1].toDouble())).toFloat()
        )
    }
}
