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
        val early = File(archive, "run-earlier-0001.ogg").apply { writeText("earlier fixture") }
        val today = File(archive, "run-today-0001.ogg")
        val next = File(archive, "run-today-0002.ogg")
        val part = File(archive, today.name + ".hash.part").apply { writeText("later fixture") }
        File(archive, TimelineJournal.FILE).writeText("""
            {"event":"run_started","run":"earlier","elapsed_ms":1,"sample_rate":16000,"wall_ms":1795107227077}
            {"event":"segment_closed","run":"earlier","file":"${early.name}"}
            {"event":"run_started","run":"today","elapsed_ms":2,"sample_rate":16000,"wall_ms":1796018160000}
            {"event":"segment_closed","run":"today","file":"${today.name}"}
            {"event":"segment_closed","run":"today","file":"${next.name}"}
        """.trimIndent())
        val library = instrumentation.startActivitySync(Intent(context, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LibraryActivity
        fun row(): BrowserRow? {
            val list = library.window.decorView.descendants().filterIsInstance<ListView>().first()
            return (0 until list.count).map { list.getItemAtPosition(it) as BrowserRow }
                .firstOrNull { it.file == archive && it.runId == "today" }
        }
        var detail: LibraryActivity? = null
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
                val target = requireNotNull(row())
                val description = context.getString(R.string.session_row_description, target.title, target.subtitle)
                library.window.decorView.descendants().firstOrNull {
                    it.contentDescription == description && it.isShown
                }?.performClick() == true
            }
            waitUntil {
                detail = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<LibraryActivity>().firstOrNull { it !== library }
                detail?.window?.decorView?.descendants()?.filterIsInstance<RecordingPlayer>()
                    ?.singleOrNull()?.currentFile?.canonicalFile == today.canonicalFile
            }
        } finally {
            instrumentation.runOnMainSync { detail?.finish(); library.finish() }
            source.deleteRecursively()
        }
    }
}
