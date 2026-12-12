package dev.koememo.phone

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dev.koememo.phone.playback.presentation.RecordingPlayer
import dev.koememo.phone.sessions.presentation.BrowserRow
import dev.koememo.phone.sessions.presentation.recordingReaderIntent
import dev.koememo.phone.sessions.infrastructure.RecordingNames
import dev.koememo.phone.sessions.infrastructure.SavedOverview
import dev.koememo.phone.transcription.domain.RecordingOverview
import dev.koememo.phone.transcription.infrastructure.offline.AsrChoice
import dev.koememo.phone.transcription.infrastructure.offline.writeJson
import dev.koememo.sync.sha256
import dev.koememo.phone.sync.infrastructure.RecordingSyncService
import dev.koememo.sync.TimelineJournal
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class LibrarySyncRefreshTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
    }

    private fun waitUntil(matches: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < deadline) {
            var matched = false
            instrumentation.runOnMainSync { matched = matches() }
            if (matched) return
            SystemClock.sleep(50)
        }
        fail("Timed out waiting for recording library to update")
    }

    @Test fun verifiedAudioAppearsInOpenLibraryAndOpensOnlyItsRecording() {
        val context = instrumentation.targetContext
        val source = File(context.filesDir, "audio/test-${UUID.randomUUID()}")
        val archive = File(source, "20261120-005346-49f298d3").apply { mkdirs() }
        val early = File(archive, "run-earlier-0001.ogg").apply { writeText("earlier " + source.name) }
        val today = File(archive, "run-today-0001.ogg")
        val next = File(archive, "run-today-0002.ogg")
        val part = File(archive, today.name + ".hash.part").apply { writeText("later " + source.name) }
        val names = RecordingNames(context)
        names.saveOverview(archive, "earlier", SavedOverview(RecordingOverview("Earlier", listOf("early"), "Other run summary"), false, "e"))
        names.saveOverview(archive, "today", SavedOverview(RecordingOverview("Today", listOf("today"), "Current run summary"), false, "t"))
        val choice = AsrChoice.from(context.getSharedPreferences("asr-model", 0).getString("selected", null))
        fun checkpoint(file: File, words: String): File {
            val json = org.json.JSONObject().put("windows", org.json.JSONArray()
                .put(org.json.JSONObject().put("start_ms", 0).put("end_ms", 1000).put("text", words)))
            return File(context.filesDir, "transcripts/${choice.key}-15s-v1-${file.sha256()}.json").also {
                writeJson(android.util.AtomicFile(it), json)
            }
        }
        val earlierWords = checkpoint(early, "Manuscript from the other run")
        val todayWords = checkpoint(part, "Manuscript for the selected run")
        File(archive, TimelineJournal.FILE).writeText("""
            {"event":"run_started","run":"earlier","elapsed_ms":1,"sample_rate":16000,"wall_ms":1795107227077}
            {"event":"segment_closed","run":"earlier","file":"${early.name}","playback_start_us":0,"end_pts_us":1000000,"sha256":"${early.sha256()}"}
            {"event":"audio_context","run":"earlier","file":"${early.name}","sha256":"${early.sha256()}","start_ms":0,"motion_count":1,"mean_enmo":0.2,"heart_count":7,"valid_heart_count":7,"heart_seconds":1,"min_bpm":69,"max_bpm":73}
            {"event":"run_started","run":"today","elapsed_ms":2,"sample_rate":16000,"wall_ms":1796018160000}
            {"event":"segment_closed","run":"today","file":"${today.name}","playback_start_us":0,"end_pts_us":1000000,"sha256":"${part.sha256()}"}
            {"event":"audio_context","run":"today","file":"${today.name}","sha256":"${part.sha256()}","start_ms":0,"motion_count":1,"mean_enmo":0.2,"heart_count":2,"valid_heart_count":2,"heart_seconds":1,"min_bpm":69,"max_bpm":73}
            {"event":"segment_closed","run":"today","file":"${next.name}"}
        """.trimIndent())
        val library = instrumentation.startActivitySync(Intent(context, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
        fun row(): BrowserRow? {
            val list = library.window.decorView.descendants().filterIsInstance<ListView>().first()
            return (0 until list.count).map { list.getItemAtPosition(it) as BrowserRow }
                .firstOrNull { it.file == archive && it.runId == "today" }
        }
        var detail: TranscriptionActivity? = null
        try {
            waitUntil { row()?.subtitle?.contains(context.getString(R.string.await_audio)) == true }
            assertTrue(part.renameTo(today))
            RecordingSyncService.libraryChanged.postValue(Unit)
            waitUntil { row()?.subtitle?.contains(context.getString(R.string.watch_run_available, 1, 2)) == true }
            next.writeText("second fixture")
            RecordingSyncService.libraryChanged.postValue(Unit)
            waitUntil { row()?.subtitle?.contains(context.getString(R.string.watch_run_ready)) == true }
            instrumentation.runOnMainSync {
                val list = library.window.decorView.descendants().filterIsInstance<ListView>().first()
                list.setSelection((0 until list.count).first { list.getItemAtPosition(it) == row() })
            }
            waitUntil {
                library.window.decorView.descendants().firstOrNull {
                    it.contentDescription?.contains("Today") == true && it.contentDescription?.contains("Current run summary") == true &&
                        it.isClickable && it.isShown
                }?.performClick() == true
            }
            waitUntil {
                detail = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<TranscriptionActivity>().firstOrNull()
                detail?.window?.decorView?.descendants()?.filterIsInstance<RecordingPlayer>()
                    ?.singleOrNull()?.currentFile?.canonicalFile == today.canonicalFile
            }
            waitUntil {
                val views = requireNotNull(detail).window.decorView.descendants()
                val text = views.filterIsInstance<android.widget.TextView>().filter { it.isShown }.map { it.text.toString() }.toList()
                context.getString(R.string.transcribe_watch_run) in text &&
                    text.any { it.contains("Manuscript for the selected run") } && "Current run summary" in text &&
                    context.getString(R.string.health_local_summary, 1, context.getString(R.string.health_local_valid, 2)) in text &&
                    text.none { it.contains("other run", ignoreCase = true) }
            }
            instrumentation.runOnMainSync {
                val menu = requireNotNull(detail).window.decorView.descendants()
                    .filterIsInstance<com.google.android.material.appbar.MaterialToolbar>().single().menu
                val archiveItem = (0 until menu.size()).map(menu::getItem).single { it.isVisible && it.title == context.getString(R.string.watch_day_archive) }
                assertTrue((0 until menu.size()).map(menu::getItem).any { it.isVisible && it.title == context.getString(R.string.session_motion) })
                assertTrue((0 until menu.size()).map(menu::getItem).any { it.isVisible && it.title == context.getString(R.string.health_title) })
                assertFalse((0 until menu.size()).map(menu::getItem).any { it.isVisible && it.title == context.getString(R.string.batch_queue) })
                (menu as androidx.appcompat.view.menu.MenuBuilder).performItemAction(archiveItem, 0)
            }
            val until = SystemClock.uptimeMillis() + 10_000
            val neutralLabel = context.getString(R.string.watch_original_archive)
            var neutral: android.view.accessibility.AccessibilityNodeInfo? = null
            while (neutral == null && SystemClock.uptimeMillis() < until) {
                val window = instrumentation.uiAutomation.rootInActiveWindow
                neutral = window?.findAccessibilityNodeInfosByText(neutralLabel)?.firstOrNull()
                if (neutral == null) { SystemClock.sleep(100); continue }
                assertTrue(window!!.findAccessibilityNodeInfosByText("Earlier").isEmpty())
                assertTrue(window.findAccessibilityNodeInfosByText("Today").isNotEmpty())
            }
            assertTrue(requireNotNull(neutral).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
            val from = detail
            waitUntil {
                val original = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<TranscriptionActivity>().firstOrNull { it != from } ?: return@waitUntil false
                val transport = android.view.inspector.WindowInspector.getGlobalWindowViews().asSequence()
                    .flatMap { it.descendants() }.filterIsInstance<RecordingPlayer>()
                    .singleOrNull { it.context === original && it.isShown }
                if (transport?.currentFile?.canonicalFile != today.canonicalFile) return@waitUntil false
                original.finish()
                true
            }
        } finally {
            instrumentation.runOnMainSync { detail?.finish(); library.finish() }
            earlierWords.delete()
            todayWords.delete()
            val key = archive.relativeTo(File(context.filesDir, "audio")).invariantSeparatorsPath
            names.overviews.edit().remove("$key#today").remove("$key#earlier").commit()
            source.deleteRecursively()
        }
    }

    @Test fun queuedOverviewChangeCannotRefreshADestroyedLibrary() {
        val context = instrumentation.targetContext
        val library = instrumentation.startActivitySync(Intent(context, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
        val preferences = RecordingNames(context).overviews
        val key = "late-update-${UUID.randomUUID()}"
        try {
            instrumentation.runOnMainSync {
                library.lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                        // Queue the notification off-main before onStop unregisters the listener.
                        kotlin.concurrent.thread { preferences.edit().putString(key, "pending").apply() }.join()
                    }
                })
                library.finish()
            }
            waitUntil { library.isDestroyed }
            assertTrue(preferences.contains(key))
            SystemClock.sleep(350) // Let any incorrectly posted 250 ms refresh execute.
            instrumentation.waitForIdleSync()
        } finally {
            preferences.edit().remove(key).apply()
        }
    }

    @Test fun missingWatchTimelineNeverFallsBackToTheArchive() {
        val context = instrumentation.targetContext
        val archive = File(context.filesDir, "audio/waiting-${UUID.randomUUID()}").apply { mkdirs() }
        File(archive, "unrelated.ogg").writeText("another recording")
        val screen = instrumentation.startActivitySync(context.recordingReaderIntent(archive)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("watchRun", "unknown"))
        try {
            waitUntil {
                val views = screen.window.decorView.descendants()
                views.filterIsInstance<android.widget.TextView>().any { it.isShown && it.text.toString() == screen.getString(R.string.watch_run_wait_timeline) } &&
                    views.filterIsInstance<RecordingPlayer>().single().currentFile == null
            }
        } finally {
            instrumentation.runOnMainSync { screen.finish() }
            archive.deleteRecursively()
        }
    }
}
