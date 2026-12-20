package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.cloud.CloudSync
import com.mobilecomputing.manual_data_logger.data.cloud.EstimationJob
import com.mobilecomputing.manual_data_logger.data.cloud.Latest
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTextTest {
    private fun known(cloud: Long?, phone: Long?) = Freshness.Known(Latest(cloud, 5, null), phone)

    @Test
    fun onlyTheLastVersionIsNotDownloadedAgain() {
        assertFalse(known(cloud = 7, phone = 7).canDownload)
        assertFalse(known(cloud = null, phone = null).canDownload)
        assertTrue(known(cloud = 8, phone = 7).canDownload)
        assertTrue(known(cloud = 8, phone = null).canDownload)
        assertTrue(Freshness.Unknown.canDownload)
        assertTrue(Freshness.Checking.canDownload)
    }

    private val run = Latest.Run(startedAt = 1_000, finishedAt = 3_400, changed = true, lights = 5)

    @Test
    fun reportsHowManyAndHowLong() {
        assertEquals("5 cycles received in 1.2 s.", downloadReport(Result.success(5), 1_240).text)
        assertEquals("1 log sent in 0.5 s.", sendReport(CloudSync.Result.Ok(1, 0), 500).text)
        assertEquals("3 logs sent in 0.5 s. 2 rejected by the server.", sendReport(CloudSync.Result.Ok(3, 2), 500).text)
        assertEquals("Nothing to send", sendReport(CloudSync.Result.Ok(0, 0), 500).title)
        assertEquals("5 cycles estimated in 2.4 s.", estimationReport(EstimationJob.Result.Done(run)).text)
        assertEquals("Nothing new", estimationReport(EstimationJob.Result.Done(run.copy(changed = false))).title)
        assertEquals("Try again in 41 s.", estimationReport(EstimationJob.Result.TooSoon(40_200)).text)
    }

    @Test
    fun reportsHowManyAndHowLong_inFrench() = inFrench {
        assertEquals("5 cycles reçus en 1,2 s.", downloadReport(Result.success(5), 1_240).text)
        assertEquals("1 log envoyé en 0,5 s.", sendReport(CloudSync.Result.Ok(1, 0), 500).text)
        assertEquals("3 logs envoyés en 0,5 s. 2 refusés par le serveur.", sendReport(CloudSync.Result.Ok(3, 2), 500).text)
        assertEquals("Rien à envoyer", sendReport(CloudSync.Result.Ok(0, 0), 500).title)
        assertEquals("5 cycles estimés en 2,4 s.", estimationReport(EstimationJob.Result.Done(run)).text)
        assertEquals("Rien de nouveau", estimationReport(EstimationJob.Result.Done(run.copy(changed = false))).title)
        assertEquals("Réessayez dans 41 s.", estimationReport(EstimationJob.Result.TooSoon(40_200)).text)
    }

    private fun failures() = listOf(
        downloadReport(Result.failure(IOException("timeout")), 1),
        sendReport(CloudSync.Result.Offline("timeout"), 1),
        estimationReport(EstimationJob.Result.Offline("timeout")),
        estimationReport(EstimationJob.Result.Done(Latest.Run(1, 2, failed = true))),
        checkReport(Freshness.Unknown, 1)
    )

    @Test
    fun aFailureIsNeverReportedAsASuccess() {
        for (report in failures()) assertTrue(report.title, report.title.endsWith(" failed"))
        for (report in inFrench { failures() }) assertTrue(report.title, report.title.startsWith("Échec"))
    }
}
