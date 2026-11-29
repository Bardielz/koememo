package dev.koememo.phone

import android.app.job.JobScheduler
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.sessions.infrastructure.loadAudioSession
import dev.koememo.phone.transcription.application.AsrLanes
import dev.koememo.phone.transcription.infrastructure.offline.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class BatchTranscriptionTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private fun until(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 120_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for transcription" }
            SystemClock.sleep(100)
        }
    }

    @Test fun batchIsDurableAndForegroundReservesOneJob() {
        val root = File(context.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "queue-test").toFile()
        val targets = (1..3).map { File(dir, "recording-$it").apply { mkdir() } }
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val choice = AsrChoice.legacy
        inst.runOnMainSync {
            assumeTrue(TranscriptionQueue.tasks(context).isEmpty())
            try {
                assertEquals(3, TranscriptionQueue.enqueue(context, targets, choice, false))
                assertEquals(0, TranscriptionQueue.enqueue(context, targets, choice, false))
                val saved = TranscriptionQueue.tasks(context)
                fun jobs() = scheduler.allPendingJobs.filter { it.service.className == TranscriptionJob::class.java.name }.map { it.id }.toSet()
                assertEquals(saved.take(2).map { it.job }.toSet(), jobs())
                OfflineTranscriptionJob.start(context, targets.last(), choice)
                assertEquals(setOf(saved[0].job, saved[2].job), jobs())
                scheduler.cancel(saved[2].job)
                TranscriptionQueue.reconcile(context)
                assertEquals(setOf(saved[0].job, saved[2].job), jobs())
                assertEquals(choice, OfflineTranscriptionJob.choice(context, File(targets[0], "001.ogg")))
                OfflineTranscriptionJob.pause(context, targets.last())
                assertEquals(saved.take(2).map { it.job }.toSet(), jobs())
            } finally {
                TranscriptionQueue.tasks(context).forEach { TranscriptionQueue.remove(context, it.token) }
                dir.deleteRecursively()
            }
        }
    }

    /** Supply three distinct AAC files and a SenseVoice model to exercise real recognizers. */
    @Test fun twoRecognizersCheckpointYieldAndDrain() {
        val fixtures = (0..2).map { File(context.cacheDir, "batch-$it.aac") }
        assumeTrue(fixtures.all { it.isFile } && AsrFamily.SENSE.directory(context).isDirectory)
        val root = File(context.filesDir, "audio").apply { mkdirs() }
        val temp = Files.createTempDirectory(root.toPath(), "batch-audio").toFile()
        val targets = fixtures.mapIndexed { i, file ->
            File(temp, "take-$i").apply { mkdir(); file.copyTo(File(this, "part.aac")) }
        }
        val clips = targets.map { loadAudioSession(it).clips.single() }
        val stores = clips.map { LocalTranscription(context, it) }
        assumeTrue(stores.all { it.snapshot().getJSONArray("windows").length() == 0 })
        val release = CountDownLatch(1)
        var live: Thread? = null
        try {
            inst.runOnMainSync {
                assumeTrue(TranscriptionQueue.tasks(context).isEmpty())
                TranscriptionQueue.enqueue(context, targets, AsrChoice.legacy, false)
            }
            until { stores.take(2).all { it.snapshot().getJSONArray("windows").length() > 0 && !it.snapshot().optBoolean("complete") } }
            val foreground = CountDownLatch(1)
            live = thread { AsrLanes.live { foreground.countDown(); release.await(60, TimeUnit.SECONDS) } }
            assertTrue(foreground.await(60, TimeUnit.SECONDS))
            val saved = stores[1].snapshot().getJSONArray("windows").length()
            assertTrue(saved > 0)
            assertFalse(stores[1].snapshot().optBoolean("complete"))
            SystemClock.sleep(300)
            assertEquals(saved, stores[1].snapshot().getJSONArray("windows").length())
            release.countDown()
            until { stores.all { it.snapshot().optBoolean("complete") } }
            assertTrue(stores.all { it.snapshot().getJSONArray("windows").length() > 1 })
            until { TranscriptionQueue.tasks(context).isEmpty() }
        } finally {
            release.countDown()
            live?.join(5000)
            inst.runOnMainSync { targets.forEach { OfflineTranscriptionJob.pause(context, it) } }
            temp.deleteRecursively()
        }
    }
}
