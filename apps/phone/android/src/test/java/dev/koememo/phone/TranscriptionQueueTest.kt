package dev.koememo.phone

import io.github.bardielz.fieldsignalkit.runtime.TaskState
import dev.koememo.phone.transcription.application.AsrLanes
import dev.koememo.phone.transcription.infrastructure.offline.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class TranscriptionQueueTest {
    private fun task(path: String, priority: Boolean = false) = TranscriptionTask(0, path, path, "asr", false, priority)

    @Test fun watchRunKeepsItsOwnStatusAndCanTakePriorityOverTheArchive() {
        val archive = task("/audio/watch")
        val selected = archive.copy(watchRun = "today", priority = true)
        val earlier = selected.copy(watchRun = "earlier", priority = false)
        val phone = task("/audio/phone")
        assertTrue(selected.covers(archive.path, "today"))
        assertFalse(earlier.covers(archive.path, "today"))
        assertFalse(archive.covers(archive.path, "today"))
        assertNotEquals(earlier.statusScope, selected.statusScope)
        assertNotEquals(archive.statusScope, selected.statusScope)
        assertEquals(listOf(selected, phone), transcriptionPlan(listOf(archive, earlier, phone, selected), 2))
    }

    @Test fun onlyMatchingPublicationsResumeMissingInputsAndPausedJobsStayPaused() {
        val pending = task("/audio/watch").copy(watchRun = "one", state = TaskState.WAIT_AUDIO)
        val model = task("/audio/phone").copy(state = TaskState.WAIT_MODEL)
        val paused = pending.copy(state = TaskState.PAUSED)
        assertTrue(transcriptionPlan(listOf(pending, model, paused), 2).isEmpty())
        assertEquals(pending, pending.wake(TaskState.WAIT_MODEL))
        assertEquals(model, model.wake(TaskState.WAIT_AUDIO))
        assertEquals(paused, paused.wake(TaskState.WAIT_AUDIO))
        assertFalse(paused.pending)
        assertEquals(2, transcriptionPlan(listOf(pending.wake(TaskState.WAIT_AUDIO), model.wake(TaskState.WAIT_MODEL)), 2).size)
    }

    @Test fun lateAudioOnlyReopensTheCompletedRunWhichOwnedTheMissingFile() {
        val original = task("/audio/watch").copy(watchRun = "one", state = TaskState.COMPLETE)
        val tokens = setOf(original.token)
        assertTrue(original.resumeLateAudio(tokens).pending)
        assertEquals(original, original.resumeLateAudio(setOf("replacement")))
        for (other in listOf(original.copy(watchRun = null), original.copy(state = TaskState.PAUSED),
            original.copy(state = TaskState.FAILED))) assertEquals(other, other.resumeLateAudio(tokens))
    }

    @Test fun prioritiesAndParentScopesShareTwoSlots() {
        val a = task("/audio/a")
        val b = task("/audio/b")
        val clip = task("/audio/a/clip.aac")
        val c = task("/audio/c", true)
        assertTrue(a.covers(clip.path))
        assertFalse(a.covers("/audio/ab"))
        assertEquals(listOf(a, b), transcriptionPlan(listOf(a, clip, b), 2))
        assertEquals(listOf(c, a), transcriptionPlan(listOf(a, b, c), 2))
        assertEquals(listOf(c), transcriptionPlan(listOf(a, b, c), 1))
    }

    @Test fun liveModelWaitsUntilBackgroundOwnerReleasesAndRestoresCapacity() {
        val pool = Executors.newFixedThreadPool(3)
        val running = CountDownLatch(2)
        val release = CountDownLatch(1)
        val request = CountDownLatch(1)
        val opened = CountDownLatch(1)
        val old = AsrLanes.changed
        AsrLanes.changed = { if (AsrLanes.offlineCapacity == 1) request.countDown() }
        try {
            repeat(2) { pool.submit { AsrLanes.offline { running.countDown(); release.await() } } }
            assertTrue(running.await(3, TimeUnit.SECONDS))
            val live = pool.submit { AsrLanes.live { opened.countDown() } }
            assertTrue(request.await(3, TimeUnit.SECONDS))
            assertEquals(1L, opened.count)
            release.countDown()
            live.get(3, TimeUnit.SECONDS)
            assertEquals(0L, opened.count)
            assertEquals(2, AsrLanes.offlineCapacity)
        } finally {
            release.countDown()
            AsrLanes.changed = old
            pool.shutdownNow()
        }
    }
}
