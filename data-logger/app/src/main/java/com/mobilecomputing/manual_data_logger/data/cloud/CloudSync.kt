package com.mobilecomputing.manual_data_logger.data.cloud

import android.content.Context
import com.mobilecomputing.manual_data_logger.BuildConfig
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import com.mobilecomputing.manual_data_logger.data.location.GpsClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Sends what the cloud has not seen yet.
 *
 * Two things call [syncNow]: [CloudSyncWorker], once a day in the background, and the "Envoyer
 * maintenant" button of the settings. They share one lock, so two uploads never run together. A
 * failure costs nothing, because the next call sends everything still missing, in batches of 100.
 *
 * One way only for now (phone -> cloud): estimating the cycles from everyone's logs comes later,
 * behind the CycleSource interface of the cycle package.
 */
class CloudSync(
    private val db: AppDatabase,
    private val api: CloudApi,
    val store: CloudStore,
) {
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
            val result = withContext(Dispatchers.IO) { run() }
            store.setLastSync(result.toLastSync())
            return result
        } finally {
            lock.unlock()
        }
    }

    /** The rows not uploaded yet, newest first. Follows the database and the uploads. */
    fun pending(): Flow<List<PendingEvent>> {
        val dao = db.trafficLightDao()
        return combine(dao.getAllPointsFlow(), dao.getAllInferredGreensFlow(), store.uploadedFlow) { points, greens, uploaded ->
            val deviceId = store.deviceId()
            val taps = points.mapNotNull { p ->
                val out = CloudEvents.fromPoint(deviceId, p)
                if (out != null && out.uploadKey in uploaded) return@mapNotNull null
                PendingEvent(
                    key = "p${p.id}",
                    datetime = p.datetime,
                    crossingId = p.crossingId,
                    kind = if (p.isRed) PendingEvent.Kind.TAP_RED else PendingEvent.Kind.TAP_GREEN,
                    sendable = out != null,
                    point = p,
                )
            }
            val crossings = greens.mapNotNull { g ->
                if (CloudEvents.fromInferred(deviceId, g).uploadKey in uploaded) return@mapNotNull null
                PendingEvent(
                    key = "g${g.id}",
                    datetime = g.datetime,
                    crossingId = g.crossingId,
                    kind = PendingEvent.Kind.CROSSING,
                    sendable = true,
                    green = g,
                )
            }
            (taps + crossings).sortedByDescending { it.datetime }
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
            // The clock that dates the events, so that the server checks that one.
            when (val r = api.postEvents(deviceId, batch.map { it.json }, GpsClock.nowMs())) {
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

    private fun Result.toLastSync(): LastSync {
        val now = System.currentTimeMillis()
        return when (this) {
            is Result.Ok -> LastSync(now, LastSync.Kind.OK, sent.toLong())
            is Result.ClockSkew -> LastSync(now, LastSync.Kind.CLOCK_SKEW, skewMs)
            is Result.Offline -> LastSync(now, LastSync.Kind.OFFLINE, 0L)
            is Result.Busy -> error("A busy call is never recorded")
        }
    }

    companion object {
        private const val BATCH = 100 // the server's limit

        /** One lock for the whole app: the worker and the button build their own [CloudSync]. */
        private val lock = Mutex()

        /** Null while CLOUD_URL is not configured in local.properties: the app then works offline as before. */
        fun create(context: Context, db: AppDatabase): CloudSync? {
            if (BuildConfig.CLOUD_URL.isBlank() || BuildConfig.CLOUD_API_KEY.isBlank()) return null
            return CloudSync(db, CloudApi(BuildConfig.CLOUD_URL, BuildConfig.CLOUD_API_KEY), CloudStore(context))
        }
    }
}
