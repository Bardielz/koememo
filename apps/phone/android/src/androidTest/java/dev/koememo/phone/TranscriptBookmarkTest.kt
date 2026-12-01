package dev.koememo.phone

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.ListView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.appbar.MaterialToolbar
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.phone.transcription.domain.ManuscriptRow
import dev.koememo.phone.transcription.domain.ParagraphBookmark
import dev.koememo.phone.transcription.infrastructure.CaptionJournal
import dev.koememo.phone.transcription.infrastructure.CaptionNotes
import dev.koememo.phone.transcription.infrastructure.TranscriptBookmarks
import dev.koememo.phone.transcription.presentation.reading.ParagraphRail
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class TranscriptBookmarkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ctx = instrumentation.targetContext

    @Test fun bookmarksSurviveReopeningOnlyInTheOriginalRecordingAndFile() {
        val root = File(ctx.filesDir, "audio").apply { mkdirs() }
        val a = Files.createTempDirectory(root.toPath(), "bookmark-a").toFile()
        val b = Files.createTempDirectory(root.toPath(), "bookmark-b").toFile()
        val first = File(a, "one.aac").apply { writeText("one") }
        val second = File(a, "two.aac").apply { writeText("two") }
        val mark = ParagraphBookmark("one", first.name, "one", 3000, "sample")
        try {
            TranscriptBookmarks(ctx, first).update(add = mark)
            assertEquals(listOf(mark), TranscriptBookmarks(ctx, a).read())
            assertEquals(listOf(mark), TranscriptBookmarks(ctx, first).read())
            assertTrue(TranscriptBookmarks(ctx, second).read().isEmpty())
            assertTrue(TranscriptBookmarks(ctx, b).read().isEmpty())
        } finally {
            TranscriptBookmarks(ctx, a).update(remove = setOf(mark.key))
            a.deleteRecursively(); b.deleteRecursively()
        }
    }

    @Test fun readerBookmarksFilteredParagraphAndReturnsToItsCurrentCorrectedText() {
        val root = File(ctx.filesDir, "audio").apply { mkdirs() }
        val dir = Files.createTempDirectory(root.toPath(), "bookmark-reader").toFile()
        val journal = CaptionJournal(dir)
        val lines = (0 until 32).map { LiveLine("sentence", it * 16000L, (it + 1) * 16000L, "Passage number [${it}]") }
        lines.forEach(journal::append)
        val chosen = lines[18]
        val corrected = "The corrected sentence from the original recording."
        fun views(view: View): Sequence<View> = sequence {
            yield(view)
            if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(views(view.getChildAt(i)))
        }
        fun waitFor(scenario: ActivityScenario<TranscriptionActivity>, block: (List<View>) -> Boolean) {
            repeat(120) {
                var ready = false
                scenario.onActivity { ready = block(views(it.window.decorView).toList()) }
                if (ready) return
                SystemClock.sleep(40)
            }
            fail("The reader did not reach the expected state")
        }
        fun clickText(label: String) {
            repeat(80) {
                var node = instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)
                    ?.firstOrNull { it.text?.toString() == label }
                while (node != null && !node.isClickable) node = node.parent
                if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
                SystemClock.sleep(50)
            }
            fail("Missing bookmark action: $label")
        }
        fun open() = ActivityScenario.launch<TranscriptionActivity>(Intent(ctx, TranscriptionActivity::class.java)
            .putExtra("path", dir.path).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val storage = TranscriptBookmarks(ctx, dir)
        try {
            open().use { scenario ->
                waitFor(scenario) { it.filterIsInstance<ListView>().single().count == lines.size }
                scenario.onActivity {
                    val children = views(it.window.decorView).toList()
                    children.filterIsInstance<EditText>().single().setText("[18]")
                    val rail = children.filterIsInstance<ParagraphRail>().single()
                    assertFalse(rail.isBookmarked(0))
                    rail.toggleBookmark(0)
                    assertTrue(rail.isBookmarked(0))
                    assertEquals(chosen.text, storage.read().single().excerpt)
                }
            }
            CaptionNotes(dir).update(chosen, "edit", corrected)
            open().use { scenario ->
                waitFor(scenario) { it.filterIsInstance<ListView>().single().count == lines.size }
                scenario.onActivity {
                    val children = views(it.window.decorView).toList()
                    children.filterIsInstance<EditText>().single().setText("[3]")
                    assertFalse(children.filterIsInstance<ParagraphRail>().single().isBookmarked(0))
                    children.filterIsInstance<MaterialToolbar>().single().showOverflowMenu()
                }
                clickText(ctx.getString(R.string.reader_bookmarks))
                clickText(ctx.getString(R.string.rail_paragraph, 19) + "\n" + corrected)
                waitFor(scenario) {
                    val list = it.filterIsInstance<ListView>().single()
                    val row = list.getItemAtPosition(list.firstVisiblePosition) as? ManuscriptRow.Caption
                    list.count == lines.size && row?.value?.edited == corrected
                }
                scenario.onActivity {
                    val rail = views(it.window.decorView).filterIsInstance<ParagraphRail>().single()
                    assertTrue(rail.isBookmarked(18))
                    rail.toggleBookmark(18)
                    assertTrue(storage.read().isEmpty())
                    storage.update(add = ParagraphBookmark("removed", null, null, null, "Former wording"))
                    views(it.window.decorView).filterIsInstance<MaterialToolbar>().single().showOverflowMenu()
                }
                clickText(ctx.getString(R.string.reader_bookmarks))
                clickText(ctx.getString(R.string.reader_bookmark_missing, "Former wording"))
                clickText(ctx.getString(R.string.reader_bookmark_remove))
                waitFor(scenario) { storage.read().isEmpty() }
            }
        } finally {
            storage.update(remove = storage.read().map { it.key }.toSet())
            dir.deleteRecursively()
        }
    }
}
