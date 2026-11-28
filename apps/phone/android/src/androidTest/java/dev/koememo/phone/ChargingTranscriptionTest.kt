package dev.koememo.phone

import android.app.job.JobScheduler
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ChargingTranscriptionTest {
    @Test fun preferenceAppliesToNewJobsAndManualPauseCancels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(TranscriptionJob.active(context) == null)
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "charge-test").toFile()
        val previous = TranscriptionJob.chargingOnly(context)
        val scheduler = context.getSystemService(JobScheduler::class.java)
        instrumentation.runOnMainSync {
            try {
                for (charging in listOf(true, false)) {
                    TranscriptionJob.setChargingOnly(context, charging)
                    TranscriptionJob.start(context, directory)
                    val job = scheduler.allPendingJobs.single { it.service.className == TranscriptionJob::class.java.name }
                    assertEquals(charging, job.isRequireCharging)
                    TranscriptionJob.pause(context, directory)
                    assertNull(TranscriptionJob.active(context))
                }
            } finally {
                TranscriptionJob.pause(context, directory)
                TranscriptionJob.setChargingOnly(context, previous)
                directory.delete()
            }
        }
    }
}
