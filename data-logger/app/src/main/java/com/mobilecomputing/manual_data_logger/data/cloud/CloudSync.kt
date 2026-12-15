package com.mobilecomputing.manual_data_logger.data.cloud

import android.content.Context
import com.mobilecomputing.manual_data_logger.BuildConfig
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Sends what the cloud has not seen yet.
 *
 * There is no background job on purpose: [syncNow] is called when the app opens, when a session
 * stops and after a tap or a crossing is saved. A failure costs nothing, because the next call
 * sends everything still missing. Safe to call often and from several places.
 *
 * One way only for now (phone -> cloud): estimating the cycles from everyone's logs comes later,
 * behind the CycleSource interface of the cycle package.
 */
class CloudSync(
    private val db: AppDatabase,
    private val api: CloudApi,
    val store: CloudStore,
) {
    private val lock = Mutex()

    sealed interface Result {
        data class Ok(val sent: Int, val rejected: Int) : Result
        /** The phone's clock is off by [skewMs]; nothing was sent because every timing would be shifted. */
        data class ClockSkew(val skewMs: Long) : Result
        data class Offline(val reason: String) : Result
        object Busy : Result
    }

    suspend fun syncNow(): Result {
        if (!lock.tryLock()) return Result.Busy
        try {
            return withContext(Dispatchers.IO) { run() }
        } finally {
            lock.unlock()
        }
    }

    private suspend fun run(): Result {
        val deviceId = store.deviceId()
        val dao = db.trafficLightDao()
        val all = dao.getAllPointsFlow().first().mapNotNull { CloudEvents.fromPoint(deviceId, it) } +
            dao.getAllInferredGreensFlow().first().map { CloudEvents.fromInferred(deviceId, it) }
        val alive = all.map { it.uploadKey }.toSet()

        val already = store.uploaded()
        var sent = 0
        var rejected = 0
        val done = HashSet<String>()
        for (batch in all.filter { it.uploadKey !in already }.chunked(BATCH)) {
            when (val r = api.postEvents(deviceId, batch.map { it.json }, System.currentTimeMillis())) {
                is CloudApi.Upload.ClockSkew -> {
                    store.markUploaded(done, alive)
                    return Result.ClockSkew(r.skewMs)
                }
                is CloudApi.Upload.Failed -> {
                    store.markUploaded(done, alive)
                    return Result.Offline(r.reason)
                }
                is CloudApi.Upload.Done -> {
                    // Rejected events are off-contract and always will be: counting them as done
                    // keeps one bad row from being resent forever.
                    batch.forEach { done += it.uploadKey }
                    sent += r.accepted + r.duplicates
                    rejected += r.rejected.size
                }
            }
        }
        store.markUploaded(done, alive)
        return Result.Ok(sent, rejected)
    }

    companion object {
        private const val BATCH = 100 // the server's limit

        /** Null while CLOUD_URL is not configured in local.properties: the app then works offline as before. */
        fun create(context: Context, db: AppDatabase): CloudSync? {
            if (BuildConfig.CLOUD_URL.isBlank() || BuildConfig.CLOUD_API_KEY.isBlank()) return null
            return CloudSync(db, CloudApi(BuildConfig.CLOUD_URL, BuildConfig.CLOUD_API_KEY), CloudStore(context))
        }
    }
}
