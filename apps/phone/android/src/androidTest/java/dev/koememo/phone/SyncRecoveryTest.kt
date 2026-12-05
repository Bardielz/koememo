package dev.koememo.phone

import android.app.job.JobScheduler
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sync.infrastructure.RecordingSyncService
import org.junit.Assert.*
import org.junit.Test

class SyncRecoveryTest {
    @Test fun pauseRemovesDurableRetryAndStaleResumeCannotRecreateIt() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = app.getSharedPreferences("sync_state", 0)
        val jobs = app.getSystemService(JobScheduler::class.java)
        fun pending() = jobs.getPendingJob(RecordingSyncService.RECOVERY_JOB)
        fun await(check: () -> Boolean) {
            val until = SystemClock.elapsedRealtime() + 12_000
            while (!check() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(50)
            assertTrue(check())
        }
        ActivityScenario.launch(LibraryActivity::class.java).use { scenario ->
            scenario.onActivity { it.startForegroundService(Intent(it, SyncService::class.java)) }
            try {
                await { pending() != null && RecordingSyncService.running }
                scenario.onActivity { it.startService(Intent(it, SyncService::class.java)
                    .setAction(RecordingSyncService.PAUSE).setData(android.net.Uri.parse("koememo://sync/older-session"))) }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                assertTrue(prefs.contains(RecordingSyncService.PENDING))
                assertTrue(pending()!!.isPersisted)
                assertEquals(prefs.getString(RecordingSyncService.PENDING, null),
                    pending()!!.extras.getString(RecordingSyncService.PENDING))
            } finally {
                scenario.onActivity { it.startService(Intent(it, SyncService::class.java).setAction(RecordingSyncService.PAUSE)) }
            }
            await { pending() == null && !RecordingSyncService.running }
            scenario.onActivity { it.startService(Intent(it, SyncService::class.java).setAction(RecordingSyncService.RESUME)) }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            assertFalse(prefs.contains(RecordingSyncService.PENDING))
            assertNull(pending())
        }
    }
}
