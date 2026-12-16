package com.mobilecomputing.manual_data_logger.data.cloud

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The last estimation of the cloud.
 *
 * @property computedAt null if there was none yet. The same as in the downloaded cycles: nothing newer.
 * @property run the last time the job ran. It may have found nothing new to compute.
 */
data class Latest(val computedAt: Long?, val lights: Int, val run: Run?) {
    /** @property finishedAt null while it is in progress */
    data class Run(
        val startedAt: Long,
        val finishedAt: Long?,
        val changed: Boolean = false,
        val lights: Int = 0,
        val failed: Boolean = false
    )
}

/** Runs the estimation in the cloud now, and waits for its end. */
class EstimationJob(private val start: () -> Start, private val latest: () -> Latest) {
    sealed interface Start {
        /** Over once a run finishes at [since] or later, on the server's clock. */
        data class Accepted(val since: Long) : Start
        data class TooSoon(val retryAfterMs: Long) : Start
    }

    sealed interface Result {
        data class Done(val run: Latest.Run) : Result
        data class TooSoon(val retryAfterMs: Long) : Result
        data class Offline(val reason: String) : Result
        /** No news of it. It may still be running. */
        data object NoAnswer : Result
    }

    suspend fun run(): Result {
        val accepted = try {
            when (val s = withContext(Dispatchers.IO) { start() }) {
                is Start.TooSoon -> return Result.TooSoon(s.retryAfterMs)
                is Start.Accepted -> s
            }
        } catch (e: IOException) {
            return Result.Offline(e.message ?: "network")
        }
        repeat((LIMIT_MS / POLL_MS).toInt()) {
            delay(POLL_MS)
            val run = try {
                withContext(Dispatchers.IO) { latest() }.run
            } catch (_: IOException) {
                null // the job goes on without us: ask again
            }
            if (run?.finishedAt != null && run.finishedAt >= accepted.since) return Result.Done(run)
        }
        return Result.NoAnswer
    }

    private companion object {
        const val POLL_MS = 2_000L
        const val LIMIT_MS = 330_000L // the cloud stops the job after 5 minutes
    }
}
