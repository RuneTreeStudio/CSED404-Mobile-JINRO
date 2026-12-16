package com.mobilecomputing.manual_data_logger.data.cloud

import com.mobilecomputing.manual_data_logger.data.cloud.EstimationJob.Result
import com.mobilecomputing.manual_data_logger.data.cloud.EstimationJob.Start
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class EstimationJobTest {
    private val before = Latest.Run(startedAt = 10, finishedAt = 20)
    private val inProgress = Latest.Run(startedAt = 101, finishedAt = null)
    private val done = Latest.Run(startedAt = 101, finishedAt = 105, changed = true, lights = 5)

    /** The successive answers of the cloud, the last one again and again. Null: no network. */
    private fun job(vararg runs: Latest.Run?, start: () -> Start = { Start.Accepted(since = 100) }): EstimationJob {
        val answers = runs.toMutableList()
        return EstimationJob(start) {
            val run = if (answers.size > 1) answers.removeAt(0) else answers.single()
            Latest(computedAt = 1, lights = 5, run = run ?: throw IOException("offline"))
        }
    }

    @Test
    fun waitsForTheEndOfTheRunItAskedFor() = runTest {
        assertEquals(Result.Done(done), job(before, inProgress, null, done).run())
    }

    @Test
    fun givesUpInTheEnd() = runTest {
        assertEquals(Result.NoAnswer, job(before).run())
        assertEquals(Result.NoAnswer, job(inProgress).run())
    }

    @Test
    fun saysWhyItCannotStart() = runTest {
        assertEquals(Result.TooSoon(40_000), job(done) { Start.TooSoon(40_000) }.run())
        assertEquals(Result.Offline("no network"), job(done) { throw IOException("no network") }.run())
    }
}
