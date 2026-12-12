package dev.koememo.phone

import android.content.Intent
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.presentation.TaskMark
import dev.koememo.phone.presentation.TaskStatusText
import dev.koememo.phone.sessions.presentation.BrowserRow
import dev.koememo.phone.sessions.presentation.SessionListRow
import dev.koememo.phone.sync.infrastructure.RecordingSyncService
import dev.koememo.phone.sync.infrastructure.SyncPhase
import dev.koememo.phone.transcription.infrastructure.offline.TranscriptionTask
import dev.koememo.phone.transcription.presentation.transcriptionLabels
import io.github.bardielz.fieldsignalkit.runtime.TaskState
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.format.DateTimeFormatter

class TaskStatusTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    private fun View.labels(): List<TaskStatusText> = when (this) {
        is TaskStatusText -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).labels() }
        else -> emptyList()
    }

    @Test fun animatedMarksUseTheThemeAndReturnTheOriginalInk() = inst.runOnMainSync {
        val base = inst.targetContext
        for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val config = Configuration(base.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            }
            val context = ContextThemeWrapper(base.createConfigurationContext(config), R.style.PhoneTheme)
            val label = TaskStatusText(context)
            val original = label.currentTextColor
            val primary = MaterialColors.getColor(label, androidx.appcompat.R.attr.colorPrimary)
            for (mark in TaskMark.entries) {
                label.showStatus("Test", mark)
                assertEquals(mark, label.taskMark)
                if (mark.periodMs > 0 || mark == TaskMark.COMPLETE) assertEquals(primary, label.currentTextColor)
                assertNotNull(label.compoundDrawablesRelative.first())
            }
            label.showStatus("", TaskMark.SYNC)
            assertNull(label.taskMark)
            assertNull(label.compoundDrawablesRelative.first())
            assertEquals(original, label.currentTextColor)
        }
    }

    @Test fun independentWatchRunsAndRecycledRowsDoNotShareStatus() = inst.runOnMainSync {
        val context = ContextThemeWrapper(inst.targetContext, R.style.PhoneTheme)
        val row = SessionListRow(context)
        val item = BrowserRow(File("/audio/test"), "Meeting", "Watch", "", runId = "a")
        val job = TranscriptionTask(1, "first", item.file.path, "local", false, watchRun = "a", state = TaskState.PAUSED)
        val other = job.copy(token = "second", watchRun = "b", state = TaskState.FAILED)
        val labels = context.transcriptionLabels(listOf(job, other))
        val status = row.labels().single()
        fun show(run: String) {
            val recording = item.copy(runId = run)
            row.bind(recording, null, true, DateTimeFormatter.ISO_TIME, labels[recording.key]) {}
        }
        show("a")
        assertEquals(TaskMark.PAUSED, status.taskMark)
        show("b")
        assertEquals(TaskMark.INTERRUPTED, status.taskMark)
        show("c")
        assertNull(status.taskMark)
        assertEquals(View.GONE, status.visibility)
        val waiting = job.copy(state = TaskState.WAIT_MODEL)
        val completed = job.copy(token = "other", state = TaskState.COMPLETE)
        assertEquals(TaskMark.PAUSED, context.transcriptionLabels(listOf(waiting, completed))[item.key]?.mark)
        assertEquals(TaskMark.COMPLETE, context.transcriptionLabels(listOf(completed))[item.key]?.mark)
    }

    @Test fun staleSyncDoesNotLoopAndMessagesDoNotDetermineTheMark() {
        val prefs = inst.targetContext.getSharedPreferences("sync_state", 0)
        val original = prefs.all
        fun publish(phase: SyncPhase, active: Boolean) {
            prefs.edit().putString("status", "Same text").putBoolean("active", active)
                .putString(RecordingSyncService.PHASE, phase.name).commit()
            inst.waitForIdleSync()
        }
        publish(SyncPhase.TRANSFER, true)
        val activity = inst.startActivitySync(Intent(inst.targetContext, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun expect(mark: TaskMark) {
                inst.waitForIdleSync()
                inst.runOnMainSync {
                    assertTrue(activity.window.decorView.labels().any { it.isShown && it.taskMark == mark })
                }
            }
            expect(TaskMark.INTERRUPTED)
            publish(SyncPhase.PAUSED, false)
            expect(TaskMark.PAUSED)
            publish(SyncPhase.COMPLETE, false)
            expect(TaskMark.COMPLETE)
        } finally {
            inst.runOnMainSync { activity.finish() }
            inst.waitForIdleSync()
            prefs.edit().putString("status", original["status"] as? String)
                .putString(RecordingSyncService.PHASE, original[RecordingSyncService.PHASE] as? String)
                .apply { if ("active" in original) putBoolean("active", original["active"] as Boolean) else remove("active") }
                .commit()
        }
    }
}
