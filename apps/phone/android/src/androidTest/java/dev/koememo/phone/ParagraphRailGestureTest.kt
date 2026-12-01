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
import dev.koememo.phone.transcription.presentation.reading.ParagraphExcerpt
import org.junit.Assert.*
import org.junit.Test

class ParagraphRailGestureTest {
    @Test fun aNarrowRailSharesTheEmptyMarginWithoutTakingTheStartOfAWord() {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.runOnMainSync {
            val context = ContextThemeWrapper(inst.targetContext, R.style.PhoneTheme)
            var jumps = 0
            val rail = ParagraphRail(context) { jumps++ }
            val list = android.widget.ListView(context)
            val row = dev.koememo.phone.transcription.presentation.CaptionRow(context).apply {
                time.visibility = View.GONE
                sensorSummary.visibility = View.GONE
                words.text = "A readable passage begins here"
            }
            list.adapter = object : android.widget.BaseAdapter() {
                override fun getCount() = 1
                override fun getItem(index: Int) = index
                override fun getItemId(index: Int) = index.toLong()
                override fun getView(index: Int, recycled: View?, parent: android.view.ViewGroup) = row
            }
            val strip = dev.koememo.phone.transcription.presentation.reading.ParagraphRailLayout(context, rail, list)
            strip.addView(rail, android.widget.LinearLayout.LayoutParams(rail.preferredWidth, -1))
            strip.addView(list, android.widget.LinearLayout.LayoutParams(0, -1, 1f))
            val host = FrameLayout(context).apply { addView(strip) }
            rail.update(1, 0)
            host.measure(View.MeasureSpec.makeMeasureSpec(650, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(650, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 650, 650)
            assertEquals((24 * context.resources.displayMetrics.density + 0.5f).toInt(), rail.width)
            val y = row.top + row.words.top + row.words.layout.getLineBaseline(0) - 1f
            fun tap(x: Float) {
                val now = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val e = MotionEvent.obtain(now, now + action * 20L, action, x, y, 0)
                    try { strip.dispatchTouchEvent(e) } finally { e.recycle() }
                }
            }
            tap(list.left + row.words.left + 2f)
            assertEquals("The first word must go to the reader", 0, jumps)
            tap(list.left + 2f)
            assertEquals("The white space next to the dial should activate it", 1, jumps)
        }
    }

    @Test fun pinchingNarrowsTheParagraphRangeAndTappingShowsSeconds() {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.runOnMainSync {
            val context = ContextThemeWrapper(inst.targetContext, R.style.PhoneTheme)
            var selected = -1
            val rail = ParagraphRail(context) { selected = it }.apply {
                positionLabel = { "19:30:56" }
                minuteLabel = { "19:30" }
                excerptFor = { ParagraphExcerpt("Meeting point") }
            }
            val host = FrameLayout(context)
            rail.update(100, 50)
            host.addView(rail, FrameLayout.LayoutParams(rail.preferredWidth, -1))
            host.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 900, 900)
            val start = SystemClock.uptimeMillis()
            var t = start
            fun event(action: Int, vararg ys: Float) {
                t += 32
                val pointers = Array(ys.size) { id -> MotionEvent.PointerProperties().apply {
                    this.id = id; toolType = MotionEvent.TOOL_TYPE_FINGER
                } }
                val coords = Array(ys.size) { id -> MotionEvent.PointerCoords().apply {
                    x = 12f; y = ys[id]; pressure = 1f; size = 0.5f
                } }
                val touch = MotionEvent.obtain(start, t, action, ys.size, pointers, coords, 0, 0, 1f, 1f, 0, 0,
                    android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                try { rail.dispatchTouchEvent(touch) } finally { touch.recycle() }
            }
            fun contains(text: String): Boolean {
                val hits = ArrayList<View>()
                host.findViewsWithText(hits, text, View.FIND_VIEWS_WITH_TEXT)
                return hits.filterIsInstance<android.widget.TextView>().any { it.text.toString() == text }
            }
            val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
            event(MotionEvent.ACTION_DOWN, 350f)
            event(MotionEvent.ACTION_POINTER_DOWN or second, 350f, 550f)
            for (distance in 120..420 step 20) event(MotionEvent.ACTION_MOVE, 450f - distance, 450f + distance)
            assertTrue(contains("19:30"))
            assertFalse(contains("19:30:56"))
            event(MotionEvent.ACTION_POINTER_UP or second, 30f, 870f)
            event(MotionEvent.ACTION_UP, 30f)
            event(MotionEvent.ACTION_DOWN, 0f)
            event(MotionEvent.ACTION_UP, 0f)
            assertTrue("A magnified range should begin after the first paragraph", selected > 0)
            assertTrue(contains("19:30:56"))
        }
    }

    @Test fun dragPreviewsBesideEitherRailAndKeepsTheLastSelectedParagraph() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.PhoneTheme)
            for (side in listOf(Gravity.LEFT, Gravity.RIGHT)) {
                val jumps = mutableListOf<Int>()
                val rail = ParagraphRail(context) { jumps.add(it) }.apply {
                    excerptFor = { index -> ParagraphExcerpt("Test excerpt ${index + 1}", "The next sentence") }
                    positionLabel = { "19:30:56" }
                    minuteLabel = { "19:30" }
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
                assertEquals("19:30:56\nTest excerpt 21\nThe next sentence", rail.createAccessibilityNodeInfo().text.toString())
                fun hasText(text: String): Boolean {
                    val hits = ArrayList<View>()
                    host.findViewsWithText(hits, text, View.FIND_VIEWS_WITH_TEXT)
                    return hits.filterIsInstance<android.widget.TextView>().any { it.text.toString() == text }
                }
                assertTrue(hasText("19:30"))
                assertFalse(hasText("19:30:56"))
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
                assertTrue(hasText("19:30:56"))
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
