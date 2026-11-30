package dev.koememo.phone

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import androidx.test.platform.app.InstrumentationRegistry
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
        val part = File(archive, today.name + ".hash.part").apply { writeText("later fixture") }
        File(archive, TimelineJournal.FILE).writeText("""
            {"event":"run_started","run":"earlier","elapsed_ms":1,"sample_rate":16000,"wall_ms":1795107227077}
            {"event":"segment_closed","run":"earlier","file":"${early.name}"}
            {"event":"run_started","run":"today","elapsed_ms":2,"sample_rate":16000,"wall_ms":1796018160000}
            {"event":"segment_closed","run":"today","file":"${today.name}"}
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
            waitUntil { row()?.hasAudio == false }
            assertTrue(part.renameTo(today))
            RecordingSyncService.libraryChanged.postValue(Unit)
            waitUntil { row()?.hasAudio == true }
            detail = instrumentation.startActivitySync(Intent(context, LibraryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("segments", archive.path)
                .putExtra("watchRun", "today")) as LibraryActivity
            waitUntil {
                detail.window.decorView.descendants().filterIsInstance<RecordingPlayer>().single().currentFile == today
            }
        } finally {
            instrumentation.runOnMainSync { detail?.finish(); library.finish() }
            source.deleteRecursively()
        }
    }
}
