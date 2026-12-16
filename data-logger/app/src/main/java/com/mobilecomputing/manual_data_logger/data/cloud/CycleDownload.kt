package com.mobilecomputing.manual_data_logger.data.cloud

import android.content.Context
import com.mobilecomputing.manual_data_logger.BuildConfig
import com.mobilecomputing.manual_data_logger.cycle.LightCycle
import com.mobilecomputing.manual_data_logger.cycle.LightTime
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The cycles the cloud estimated from everyone's logs, kept in [file] so that they work offline.
 *
 * They come all at once: asking for some lights only would tell the server where the user is.
 *
 * @param fetch the answer of GET /cycles. Throws an [IOException] if it cannot be had.
 */
class CycleDownload(private val file: File, private val fetch: () -> String) {
    private val lock = Mutex()
    private var loaded = false
    private val current = MutableStateFlow<Downloaded?>(null)

    /** By light id. Null until the first download. */
    val cycles: Flow<Map<String, LightCycle>?> = flow {
        lock.withLock { load() }
        emitAll(current.map { it?.cycles })
    }

    /** When the cloud worked out the downloaded cycles, on its clock. */
    val computedAt: Flow<Long?> = flow {
        emit(currentComputedAt())
        emitAll(current.map { it?.computedAt })
    }.distinctUntilChanged()

    suspend fun currentComputedAt(): Long? = lock.withLock {
        load()
        current.value?.computedAt
    }

    /** Returns how many lights have a cycle. After a failure, the previous cycles stay. */
    suspend fun download(): Result<Int> = lock.withLock { fetchAndKeep() }

    /** Downloads unless it was already done since the last [READY_HOUR]. */
    suspend fun downloadIfStale(nowMs: Long = System.currentTimeMillis()) {
        lock.withLock {
            load()
            if (current.value == null || signalDay(file.lastModified()) != signalDay(nowMs)) fetchAndKeep()
        }
    }

    private suspend fun fetchAndKeep(): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val text = fetch()
            val downloaded = parse(text) // before writing: an answer that cannot be read must not replace a good one
            file.writeText(text)
            loaded = true
            current.value = downloaded
            Result.success(downloaded.cycles.size)
        } catch (e: IOException) {
            Result.failure(e)
        }
    }

    private suspend fun load() {
        if (loaded) return
        current.value = withContext(Dispatchers.IO) {
            try {
                if (file.exists()) parse(file.readText()) else null
            } catch (_: IOException) {
                null // downloaded again at the next occasion
            }
        }
        loaded = true
    }

    /** The answer of GET /cycles (cloud/README.md). */
    private class Answer(val version: Int, val computedAt: Long?, val cycles: List<LightCycle>)

    private class Downloaded(val computedAt: Long?, val cycles: Map<String, LightCycle>)

    companion object {
        private const val VERSION = 1 // the contract this app understands

        /** From this hour, in Korea, the cloud has the cycles of the day. */
        private const val READY_HOUR = 4

        private val json = Moshi.Builder().add(KotlinJsonAdapterFactory()).build().adapter(Answer::class.java)

        private fun signalDay(epochMs: Long) = LightTime(epochMs - READY_HOUR * 3_600_000L).day

        private fun parse(text: String): Downloaded {
            val answer = try {
                json.fromJson(text)
            } catch (e: JsonDataException) {
                throw IOException("unexpected answer", e)
            }
            if (answer?.version != VERSION) throw IOException("unknown version ${answer?.version}")
            return Downloaded(answer.computedAt, answer.cycles.associateBy { it.lightId })
        }

        @Volatile
        private var instance: CycleDownload? = null

        /** One for the whole app, so that the screens follow what the worker downloads. */
        fun get(context: Context): CycleDownload = instance ?: synchronized(this) {
            instance ?: CycleDownload(File(context.applicationContext.filesDir, "cycles.json")) {
                if (BuildConfig.CLOUD_URL.isBlank() || BuildConfig.CLOUD_API_KEY.isBlank()) {
                    throw IOException("no cloud in this build")
                }
                CloudApi(BuildConfig.CLOUD_URL, BuildConfig.CLOUD_API_KEY).getCycles()
            }.also { instance = it }
        }
    }
}
