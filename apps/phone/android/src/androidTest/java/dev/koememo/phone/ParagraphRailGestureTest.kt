package dev.koememo.phone

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.platform.app.InstrumentationRegistry
import dev.koememo.phone.transcription.presentation.reading.ParagraphRail
import org.junit.Assert.*
import org.junit.Test

class ParagraphRailGestureTest {
    @Test fun dragPreviewsBesideEitherRailAndKeepsTheLastSelectedParagraph() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.PhoneTheme)
            for (side in listOf(Gravity.LEFT, Gravity.RIGHT)) {
                val jumps = mutableListOf<Int>()
                val rail = ParagraphRail(context) { jumps.add(it) }.apply {
                    previewText = { index -> "00:15\nTest excerpt ${index + 1}" }
                }
                val host = FrameLayout(context).apply {
                    addView(rail, FrameLayout.LayoutParams(72, -1, side))
                    measure(View.MeasureSpec.makeMeasureSpec(620, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
                }
                rail.update(41, 0)
                host.measure(View.MeasureSpec.makeMeasureSpec(620, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, 620, 720)
                fun touch(action: Int, y: Float) {
                    val now = SystemClock.uptimeMillis()
                    val event = MotionEvent.obtain(now, now, action, 36f, y, 0)
                    try { assertTrue(rail.onTouchEvent(event)) } finally { event.recycle() }
                }
                fun draw() = Bitmap.createBitmap(620, 720, Bitmap.Config.ARGB_8888).also { host.draw(Canvas(it)) }
                val blank = draw()
                touch(MotionEvent.ACTION_DOWN, 0f)
                touch(MotionEvent.ACTION_MOVE, 360f)
                val index = jumps.last()
                assertEquals(20, index)
                rail.update(41, 0)
                assertEquals("00:15\nTest excerpt 21", rail.createAccessibilityNodeInfo().text.toString())
                val preview = draw()
                val xs = if (side == Gravity.LEFT) 73..420 else 200..547
                fun changed(picture: Bitmap) = (300..420 step 4).any { y ->
                    xs.step(4).any { x -> blank.getPixel(x, y) != picture.getPixel(x, y) }
                }
                assertTrue("Expected a preview inside the reading pane", changed(preview))
                touch(MotionEvent.ACTION_UP, 360f)
                assertEquals(listOf(0, 20), jumps)
                assertFalse("Preview still covers text after release", changed(draw()))
                touch(MotionEvent.ACTION_DOWN, 719f)
                assertEquals(40, jumps.last())
                touch(MotionEvent.ACTION_CANCEL, 719f)
                rail.update(1, 0)
                assertEquals(View.VISIBLE, rail.visibility)
                // A tap pins the excerpt, a second tap on the same mark dismisses it.
                touch(MotionEvent.ACTION_DOWN, 360f)
                touch(MotionEvent.ACTION_UP, 360f)
                assertEquals(2, host.childCount)
                assertTrue(host.getChildAt(1).isImportantForAccessibility)
                touch(MotionEvent.ACTION_DOWN, 360f)
                touch(MotionEvent.ACTION_UP, 360f)
                assertEquals(1, host.childCount)
                assertTrue(rail.performClick())
                assertEquals(2, host.childCount)
                rail.update(0, 0)
                assertEquals(1, host.childCount)
                assertEquals(View.GONE, rail.visibility)
            }
        }
    }
}
