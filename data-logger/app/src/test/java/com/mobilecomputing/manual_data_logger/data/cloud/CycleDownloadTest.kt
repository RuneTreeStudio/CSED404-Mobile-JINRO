package com.mobilecomputing.manual_data_logger.data.cloud

import com.mobilecomputing.manual_data_logger.cycle.DayKind
import com.mobilecomputing.manual_data_logger.cycle.Estimate
import com.mobilecomputing.manual_data_logger.cycle.NextGreen
import com.mobilecomputing.manual_data_logger.cycle.TimeWindow
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CycleDownloadTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "cycles.json") }
    private var answer: String? = answerWith("osm:way/1")
    private var calls = 0

    private fun download() = CycleDownload(file) {
        calls++
        answer ?: throw IOException("offline")
    }

    /** As the server writes it: see _pattern in cloud/src/lambdas/estimate.py. */
    private fun answerWith(id: String, version: Int = 1) = """
        {"version": $version, "computedAt": 1797300000000, "cycles": [{"lightId": "$id", "patterns": [{
        "windows": [{"day": "SUNDAY", "from": 68400, "to": 68999}], "cycleSeconds": 120, "confidence": 0.96,
        "options": [{"seconds": 120, "probability": 0.96}], "greenStart": {"seconds": 14.0, "margin": 2.0, "below": 1.0, "above": 2.0},
        "greenLength": {"seconds": 28.0, "margin": 4.0, "below": 4.0, "above": 3.0}, "startSeen": true,
        "greenMeasured": false, "sameStartEveryDay": 0.5, "nextGreen": {"lightIds": ["osm:way/2"],
        "after": {"seconds": 40.0, "margin": 3.0, "below": 3.0, "above": 3.0}},
        "logs": 6, "days": 1, "lastDay": 20800, "lastLogMs": 1797200000000}]}]}"""

    @Test
    fun theCyclesOfTheCloudAreReadAndKept() = runBlocking {
        assertNull(download().cycles.first())
        assertEquals(1, download().download().getOrThrow())

        val pattern = download().cycles.first()!!.getValue("osm:way/1").patterns.single() // another launch
        assertEquals(1, calls)
        assertEquals(1_797_300_000_000, download().computedAt.first())
        assertEquals(120, pattern.cycleSeconds)
        assertEquals(Estimate(14.0, below = 1.0, above = 2.0), pattern.greenStart)
        assertEquals(NextGreen(listOf("osm:way/2"), Estimate(40.0, 3.0)), pattern.nextGreen)
        assertEquals(listOf(TimeWindow(DayKind.SUNDAY, 68_400, 68_999)), pattern.windows)
        assertEquals(1_797_200_000_000, pattern.lastLogMs)
    }

    @Test
    fun aFailureKeepsThePreviousCycles() = runBlocking {
        val download = download()
        download.download()
        for (bad in listOf(null, "<html>", "{}", "", answerWith("osm:way/2", version = 2))) {
            answer = bad
            assertTrue("$bad", download.download().isFailure)
            assertEquals(setOf("osm:way/1"), download.cycles.first()!!.keys)
            assertEquals(setOf("osm:way/1"), download().cycles.first()!!.keys)
        }
    }

    @Test
    fun anUnreadableFileCountsAsNoDownload() = runBlocking {
        file.writeText("{\"version\": 1, \"cyc")
        val download = download()
        assertNull(download.cycles.first())
        download.downloadIfStale()
        assertEquals(1, download.cycles.first()!!.size)
    }

    @Test
    fun downloadsOnceADayFromFourInKorea() = runBlocking {
        val midnight = 20_800 * 86_400_000L - 9 * 3_600_000L // in Korea
        fun at(hour: Double) = midnight + (hour * 3_600_000).toLong()
        val download = download()
        download.downloadIfStale(at(-2.0))
        assertEquals(1, calls)
        file.setLastModified(at(-2.0)) // 22:00 the day before
        download.downloadIfStale(at(3.9))
        assertEquals(1, calls)
        download.downloadIfStale(at(4.1))
        assertEquals(2, calls)
        file.setLastModified(at(4.1))
        download.downloadIfStale(at(27.9))
        assertEquals(2, calls)
    }
}
