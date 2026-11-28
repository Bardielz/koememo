package dev.koememo.phone

import android.content.Intent
import android.os.SystemClock
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.transcription.domain.LiveCaption
import dev.koememo.phone.transcription.domain.LiveLine
import dev.koememo.phone.transcription.presentation.LiveCaptionViewport
import dev.koememo.phone.transcription.presentation.LiveRecordingDock
import org.junit.Assert.*
import org.junit.Test

class LiveRecordingDockTest {
    private fun dockIn(view: View): LiveRecordingDock? {
        if (view is LiveRecordingDock) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            dockIn(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    @Test fun longDraftFollowsInDockAndSheetUntilReaderScrollsAway() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val activity = inst.startActivitySync(Intent(inst.targetContext, LibraryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val lines = (1..15).map { LiveLine("sentence", it.toLong(), it + 1L, "Sentence $it") }
        val draft = (1..30).joinToString("\n") { "Line $it" }
        lateinit var dock: LiveRecordingDock
        lateinit var viewport: LiveCaptionViewport
        fun latestIsVisible() {
            val text = viewport.getChildAt(0) as TextView
            assertTrue(text.lineCount > 4)
            assertTrue("Viewport never scrolled", viewport.scrollY > 0)
            assertFalse("Last line is clipped", viewport.canScrollVertically(1))
        }
        fun layoutPass() {
            inst.waitForIdleSync()
            // Wait for a traversal in the dialog's window as well as the activity's.
            inst.runOnMainSync { viewport.requestLayout() }
            inst.waitForIdleSync()
        }
        try {
            inst.waitForIdleSync()
            inst.runOnMainSync {
                dock = requireNotNull(dockIn(activity.window.decorView))
                viewport = (dock.controls.parent as ViewGroup).getChildAt(2) as LiveCaptionViewport
                dock.recordingState(true, true)
                dock.update(LiveCaption(lines, draft))
            }
            layoutPass()
            inst.runOnMainSync {
                latestIsVisible()
                dock.update(LiveCaption(lines, draft + "\nNew partial"))
            }
            layoutPass()
            inst.runOnMainSync {
                latestIsVisible()
                val start = SystemClock.uptimeMillis()
                fun touch(action: Int, time: Long, y: Float) {
                    val event = MotionEvent.obtain(start, start + time, action, dock.width / 2f, y, 0)
                    try { dock.dispatchTouchEvent(event) } finally { event.recycle() }
                }
                touch(MotionEvent.ACTION_DOWN, 0, dock.height - 5f)
                touch(MotionEvent.ACTION_MOVE, 50, dock.height / 2f)
                touch(MotionEvent.ACTION_UP, 100, 1f)
                assertTrue("Upward drag failed to expand", dock.expanded)
            }
            layoutPass()
            inst.runOnMainSync {
                latestIsVisible()
                assertTrue((viewport.getChildAt(0) as TextView).text.startsWith("Sentence 1\n"))
                viewport.scrollTo(0, 0)
                dock.update(LiveCaption(lines, draft + "\nRevised partial"))
            }
            layoutPass()
            inst.runOnMainSync {
                assertEquals("Reader was pulled away from earlier text", 0, viewport.scrollY)
                assertTrue((viewport.getChildAt(0) as TextView).text.endsWith("New partial"))
                viewport.scrollTo(0, viewport.getChildAt(0).height)
            }
            layoutPass()
            inst.runOnMainSync {
                assertTrue((viewport.getChildAt(0) as TextView).text.endsWith("Revised partial"))
                dock.update(LiveCaption(lines, draft + "\nFinal revision\nAnother line"))
            }
            layoutPass()
            inst.runOnMainSync {
                latestIsVisible()
                val next = LiveLine("sentence", 16, 42, "Final revision")
                dock.update(LiveCaption(lines + next, "Current sentence"))
            }
            layoutPass()
            inst.runOnMainSync {
                latestIsVisible()
                val text = viewport.getChildAt(0) as TextView
                val styled = text.text as Spanned
                val history = styled.getSpans(0, styled.length, ForegroundColorSpan::class.java).single()
                assertEquals("Current sentence", styled.subSequence(styled.getSpanEnd(history), styled.length).toString())
                val layout = text.layout
                val baseline = text.paddingTop + layout.getLineBaseline(layout.lineCount - 1) - viewport.scrollY
                assertTrue("Active line should sit within the reading area", baseline in viewport.height / 3..viewport.height * 2 / 3)
                dock.update(LiveCaption(lines, draft))
                dock.collapse()
            }
            layoutPass()
            inst.runOnMainSync {
                assertFalse(dock.expanded)
                assertTrue(dock.controls.isAttachedToWindow)
                latestIsVisible()
            }
        } finally { inst.runOnMainSync { activity.finish() } }
    }
}
