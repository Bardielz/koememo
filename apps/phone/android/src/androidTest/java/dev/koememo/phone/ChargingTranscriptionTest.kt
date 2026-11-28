package dev.koememo.phone

import android.app.job.JobScheduler
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.transcription.infrastructure.offline.OfflineTranscriptionJob
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ChargingTranscriptionTest {
    @Test fun preferenceAppliesToNewJobsAndManualPauseCancels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(OfflineTranscriptionJob.active(context) == null)
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "charge-test").toFile()
        val previous = OfflineTranscriptionJob.chargingOnly(context)
        val scheduler = context.getSystemService(JobScheduler::class.java)
        instrumentation.runOnMainSync {
            try {
                for (charging in listOf(true, false)) {
                    OfflineTranscriptionJob.setChargingOnly(context, charging)
                    OfflineTranscriptionJob.start(context, directory)
                    val job = scheduler.allPendingJobs.single { it.service.className == TranscriptionJob::class.java.name }
                    assertEquals(charging, job.isRequireCharging)
                    OfflineTranscriptionJob.pause(context, directory)
                    assertNull(OfflineTranscriptionJob.active(context))
                }
            } finally {
                OfflineTranscriptionJob.pause(context, directory)
                OfflineTranscriptionJob.setChargingOnly(context, previous)
                directory.delete()
            }
        }
    }
}
