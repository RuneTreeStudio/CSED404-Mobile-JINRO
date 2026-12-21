package com.mobilecomputing.manual_data_logger.sensing

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import com.mobilecomputing.manual_data_logger.MainActivity
import com.mobilecomputing.manual_data_logger.R
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import com.mobilecomputing.manual_data_logger.data.db.InferredGreen
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import com.mobilecomputing.manual_data_logger.data.location.LocationService
import com.mobilecomputing.manual_data_logger.data.sensor.CompassService
import com.mobilecomputing.manual_data_logger.ui.AppLanguage
import com.mobilecomputing.manual_data_logger.ui.findingPosition
import com.mobilecomputing.manual_data_logger.ui.stopLabel
import com.mobilecomputing.manual_data_logger.ui.summary
import com.mobilecomputing.manual_data_logger.ui.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Feeds GPS, accelerometer and compass into a [SensingEngine] while a session runs.
 *
 * Sampling follows the engine's [Tier]: GPS slows down away from crossings, and the motion sensors
 * and wake lock are only used near one. Everything runs on the main thread.
 */
class SensingService : Service(), SensorEventListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Outlives the session, so a last-second observation is still saved.
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val engine = SensingEngine(::saveCrossed)
    private val tier = MutableStateFlow(Tier.NEAR)
    private val database by lazy { AppDatabase.getDatabase(this) }
    private val compass by lazy { CompassService(this, tracksYaw = true) }
    private val sensorManager by lazy { getSystemService(Context.SENSOR_SERVICE) as SensorManager }
    private val powerManager by lazy { getSystemService(Context.POWER_SERVICE) as PowerManager }
    private val wakeLock by lazy {
        powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jinro:near-crossing")
            .apply { setReferenceCounted(false) }
    }

    // Not polled: without GPS indoors nothing runs, and the phone may be taken out and put back.
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onScreenChanged()
    }

    private var started = false
    private var listening = false
    private var recorder: SessionRecorder? = null
    private var motionJob: Job? = null
    private var lastFixMs = 0L
    private var notificationText = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
        } else if (!started) {
            started = true
            startSession()
        }
        // Android would not let a restarted location service run from the background anyway.
        return START_NOT_STICKY
    }

    /** Again when the language changes: Android then renames the channel in its settings. */
    private fun createChannel() {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(tr("Crossing tracking", "Suivi des passages piétons"))
                .build()
        )
    }

    private fun startSession() {
        createChannel()
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(findingPosition()),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } catch (e: RuntimeException) { // permission revoked, or the app left the foreground
            Log.e(TAG, "Cannot start sensing", e)
            stopSelf()
            return
        }

        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            recorder = SessionRecorder(this, saveScope)
        }
        SensingSession.attach(engine)
        val screenChanges = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
        ContextCompat.registerReceiver(this, screenReceiver, screenChanges, ContextCompat.RECEIVER_NOT_EXPORTED)
        listening = true
        onScreenChanged()
        scope.launch {
            database.crossingDao().getAllFlow().collect {
                engine.setCrossings(it)
                onStateChanged()
            }
        }
        collectLocation()
        scope.launch { recordingTrack().drop(1).collect { notify(notificationText) } }
        // A language chosen in the settings shows at once, not at the next change of state.
        scope.launch {
            snapshotFlow { AppLanguage.current }.drop(1).collect {
                createChannel()
                notificationText = engine.state.summary()
                notify(notificationText)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun collectLocation() {
        val locationService = LocationService(this)
        scope.launch {
            // A run is drawn from its positions, and its pace read from them: far from crossings, the tiers would cut its
            // corners and miss its stops, screen off too. So for a route followed as well.
            combine(tier, SensingSession.watched, SensingSession.fastGps) { tier, watched, recording ->
                if (watched || recording) SensingConfig.WATCHED_INTERVAL_MS else tier.intervalMs
            }.distinctUntilChanged().flatMapLatest {
                locationService.locationUpdates(it)
            }.catch {
                Log.e(TAG, "Location updates failed", it)
                stopSelf()
            }.collect(::onLocation)
        }
    }

    /** The notification says so while a run is recorded, but not while a route is followed. */
    private fun recordingTrack() = SensingSession.track.map { it?.recording == true }.distinctUntilChanged()

    private fun onLocation(location: Location) {
        val now = SystemClock.elapsedRealtime()
        val fixMs = LocationCompat.getElapsedRealtimeMillis(location)
        // Each new request may begin by repeating a cached fix.
        if (fixMs <= lastFixMs || now - fixMs > MAX_DELIVERY_DELAY_MS) return
        lastFixMs = fixMs

        val fix = Fix(
            elapsedMs = fixMs,
            latitude = location.latitude,
            longitude = location.longitude,
            accuracy = if (location.hasAccuracy()) location.accuracy else UNKNOWN_ACCURACY_M,
            speed = if (location.hasSpeed()) location.speed else null,
            course = if (location.hasBearing()) location.bearing else null,
            courseAccuracy = if (LocationCompat.hasBearingAccuracy(location)) {
                LocationCompat.getBearingAccuracyDegrees(location)
            } else {
                null
            }
        )
        engine.setDeclination(
            GeomagneticField(
                location.latitude.toFloat(),
                location.longitude.toFloat(),
                location.altitude.toFloat(),
                System.currentTimeMillis()
            ).declination
        )
        readCompass(now)
        val state = engine.onFix(fix, now)
        recorder?.fix(fix, state)
        SensingSession.onFix(fix)
        onStateChanged()
    }

    private fun onStateChanged() {
        val state = engine.state
        tier.value = state.tier
        setMotionSensors(state.tier.usesMotionSensors)
        SensingSession.publish(state)

        val text = state.summary()
        if (text != notificationText) {
            notificationText = text
            notify(text)
        }
    }

    @SuppressLint("WakelockTimeout") // released by tier changes and onDestroy; waits are capped by PollingPolicy
    private fun setMotionSensors(on: Boolean) {
        if (on == (motionJob != null)) return
        if (on) {
            wakeLock.acquire()
            sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sensorManager.registerListener(this, it, ACCELEROMETER_PERIOD_US)
            }
            compass.onRotation = { recorder?.rotation(SystemClock.elapsedRealtime(), it) }
            compass.start()
            motionJob = scope.launch {
                while (isActive) {
                    delay(1_000)
                    val now = SystemClock.elapsedRealtime()
                    readCompass(now)
                    engine.refresh(now)
                    onStateChanged()
                }
            }
        } else {
            motionJob?.cancel()
            motionJob = null
            sensorManager.unregisterListener(this)
            compass.stop()
            wakeLock.release()
        }
    }

    private fun onScreenChanged() {
        val on = powerManager.isInteractive
        engine.setScreenOn(on)
        recorder?.screen(SystemClock.elapsedRealtime(), on)
    }

    private fun readCompass(nowMs: Long) {
        compass.reading.value?.let {
            val yaw = compass.takeYaw()
            engine.onCompass(nowMs, it.magneticHeading, it.tilt)
            if (yaw != null) engine.onYaw(nowMs, yaw.compass, yaw.gyro, yaw.heldToRead)
            recorder?.compass(nowMs, it.magneticHeading, it.tilt, yaw)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        val magnitude = sqrt(x * x + y * y + z * z)
        val elapsedMs = SystemClock.elapsedRealtime() // event.timestamp's clock varies by device
        engine.onAccelerometer(elapsedMs, magnitude)
        recorder?.accelerometer(elapsedMs, magnitude, x, y, z)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun saveCrossed(crossed: Crossed) {
        val bootedAt = GpsClock.nowMs() - SystemClock.elapsedRealtime()
        saveScope.launch {
            database.saveInferredGreen(
                InferredGreen(
                    crossingId = crossed.crossing.id,
                    crossingDirection = crossed.direction,
                    datetime = bootedAt + crossed.startedMs,
                    endDatetime = bootedAt + crossed.endedMs,
                    waitDurationMs = crossed.waitMs,
                    confidence = crossed.confidence.toFloat()
                )
            )
        }
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, SensingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sensing)
            .setContentTitle(
                if (SensingSession.track.value?.recording == true) tr("Recording a run", "Enregistrement du parcours")
                else tr("Tracking on", "Suivi en cours")
            )
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, stopLabel(), stop)
            .build()
    }

    @SuppressLint("MissingPermission") // without the permission Android just hides the update
    private fun notify(text: String) {
        NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(text))
    }

    override fun onDestroy() {
        if (listening) unregisterReceiver(screenReceiver)
        setMotionSensors(false)
        scope.cancel()
        engine.finish()
        recorder?.close()
        SensingSession.detach()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "SensingService"
        const val ACTION_STOP = "com.mobilecomputing.manual_data_logger.STOP_SENSING"
        const val CHANNEL_ID = "sensing"
        const val NOTIFICATION_ID = 1
        const val ACCELEROMETER_PERIOD_US = 40_000
        const val MAX_DELIVERY_DELAY_MS = 10_000L
        const val UNKNOWN_ACCURACY_M = 100f
    }
}
