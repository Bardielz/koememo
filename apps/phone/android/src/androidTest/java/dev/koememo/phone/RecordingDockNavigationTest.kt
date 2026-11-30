package dev.koememo.phone

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.transcription.presentation.LiveRecordingDock
import org.junit.Assert.*
import org.junit.Test

class RecordingDockNavigationTest {
    private fun findDock(view: View): LiveRecordingDock? {
        if (view is LiveRecordingDock) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            findDock(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    @Test fun horizontalDragKeepsControlsAndButtonOpensNamedPane() {
        ActivityScenario.launch(LibraryActivity::class.java).use { scenario ->
            lateinit var dock: LiveRecordingDock
            scenario.onActivity { activity ->
                dock = requireNotNull(findDock(activity.window.decorView))
                dock.recordingState(true, false)
                val start = SystemClock.uptimeMillis()
                fun touch(action: Int, offset: Long, x: Float, y: Float) {
                    val event = MotionEvent.obtain(start, start + offset, action, x, y, 0)
                    try { dock.dispatchTouchEvent(event) } finally { event.recycle() }
                }
                val x = dock.width * 0.25f
                val y = dock.height - 2f
                touch(MotionEvent.ACTION_DOWN, 0, x, y)
                touch(MotionEvent.ACTION_MOVE, 30, x * 2, y)
                touch(MotionEvent.ACTION_MOVE, 60, x, 0f)
                touch(MotionEvent.ACTION_UP, 80, x, 0f)
                assertFalse(dock.expanded)
                assertTrue(dock.expandButton.performClick())
                assertTrue(dock.expanded)
                assertEquals(activity.getString(R.string.live_sheet_title),
                    (dock.controls.parent as View).accessibilityPaneTitle)
                assertEquals(activity.getString(R.string.live_collapse), dock.expandButton.contentDescription)
                dock.expandButton.performClick()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { activity ->
                assertFalse(dock.expanded)
                assertTrue(dock.controls.isAttachedToWindow)
                assertEquals(activity.getString(R.string.live_expand), dock.expandButton.contentDescription)
                assertNull((dock.controls.parent as View).accessibilityPaneTitle)
            }
        }
    }
}
