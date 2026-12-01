package dev.koememo.phone.transcription.presentation.reading

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** An edge dial over filtered paragraphs. A tap pins an excerpt, a drag previews until release. */
internal class ParagraphRail(context: Context, private val jump: (Int) -> Unit) : View(context) {
    var excerptFor: (Int) -> ParagraphExcerpt = { ParagraphExcerpt("") }
    var minuteLabel: (Int) -> String = { positionLabel(it) }
    var isBookmarked: (Int) -> Boolean = { false }
    var toggleBookmark: (Int) -> Unit = {}
    var positionLabel: (Int) -> String = { context.getString(R.string.rail_paragraph, it + 1) }
    var onPinned: (Boolean) -> Unit = {}
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val activeInk = MaterialColors.getColor(this, MaterialR.attr.colorOnSurface)
    private val secondary = MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant)
    private val inactive = MaterialColors.getColor(this, MaterialR.attr.colorOutline)
    val preferredWidth get() = dp(24)
    private val preview: ParagraphExcerptCard = ParagraphExcerptCard(context) {
        toggleBookmark(selected)
        bindPreview(selected)
    }.apply {
        setOnClickListener { dismissPreview() }
    }
    private var host: FrameLayout? = null
    private var pinned = false
    private var scrubbing = false
    private var moved = false
    private var previousPin = -1
    private var downY = 0f
    private var previewIndex = -1
    private var selected = 0
    private var count = 0
    private var zoom = 1f
    private var firstMark = 0
    private var scaledGesture = false
    private val visibleCount get() = (count / zoom).roundToInt().coerceIn(minOf(count, 3), count)
    private val usableHeight get() = (height - dp(16)).coerceAtLeast(1)
    private val markCount get() = minOf(visibleCount, 1 + usableHeight / dp(10)).coerceAtLeast(1)
    private val trackHeight get() = minOf(usableHeight.toFloat(), (markCount - 1) * dp(14).toFloat())
    private val trackTop get() = (height - trackHeight) / 2f
    private val leftSide get() = (parent as? View)?.let { left <= it.width - right } ?: true
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            scaledGesture = true
            return count > 3
        }
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val anchor = indexAt(detector.focusY)
            zoom = (zoom * detector.scaleFactor).coerceIn(1f, maxOf(1f, minOf(8f, count / 3f)))
            val fraction = ((detector.focusY - trackTop) / trackHeight.coerceAtLeast(1f)).coerceIn(0f, 1f)
            firstMark = (anchor - fraction * (visibleCount - 1)).roundToInt().coerceIn(0, count - visibleCount)
            go(anchor)
            showPreview(anchor, detector.focusY)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    init {
        visibility = GONE
        isFocusable = true
        isClickable = true
        contentDescription = context.getString(R.string.paragraph_rail)
    }

    fun update(size: Int, current: Int) {
        // A ListView may bottom-align several final paragraphs at the same scroll position.
        if ((scrubbing || pinned) && size == count) return
        if (size != count) {
            dismissPreview()
            zoom = 1f
            firstMark = 0
        }
        count = size
        selected = current.coerceIn(0, (size - 1).coerceAtLeast(0))
        revealSelected()
        visibility = if (size > 0) VISIBLE else GONE
        updateDescription()
        invalidate()
    }

    private fun updateDescription() {
        stateDescription = if (count == 0) null else
            listOf(context.getString(R.string.paragraph_position, selected + 1, count), positionLabel(selected)).distinct().joinToString(" · ")
    }

    private fun go(index: Int) {
        selected = index.coerceIn(0, count - 1)
        revealSelected()
        updateDescription()
        invalidate()
        jump(selected)
    }

    private fun revealSelected() {
        if (count > 0 && selected !in firstMark until firstMark + visibleCount) {
            firstMark = (selected - visibleCount / 2).coerceIn(0, count - visibleCount)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (count == 0) return
        val marks = markCount
        val active = ((selected - firstMark).toFloat() * (marks - 1) / (visibleCount - 1).coerceAtLeast(1)).roundToInt()
        val step = trackHeight / (marks - 1).coerceAtLeast(1)
        val left = leftSide
        val edge = if (left) dp(4).toFloat() else (width - dp(4)).toFloat()
        for (i in 0 until marks) {
            val distance = abs(i - active)
            val length = dp(when (distance) { 0 -> 18; 1 -> 14; 2 -> 10; 3 -> 7; else -> 4 })
            ink.color = when (distance) { 0 -> activeInk; 1 -> secondary; else -> inactive }
            ink.strokeWidth = dp(if (distance == 0) 2 else 1).toFloat()
            val y = trackTop + i * step
            canvas.drawLine(edge, y, if (left) edge + length else edge - length, y, ink)
        }
    }

    private fun indexAt(y: Float) = firstMark + (((y - trackTop) / trackHeight.coerceAtLeast(1f))
        .coerceIn(0f, 1f) * (visibleCount - 1)).roundToInt()

    private fun bindPreview(index: Int) {
        preview.bind(excerptFor(index), if (pinned) positionLabel(index) else minuteLabel(index), pinned, isBookmarked(index))
    }

    private fun showPreview(index: Int, y: Float) {
        val frame = generateSequence(parent as? android.view.ViewGroup) { it.parent as? android.view.ViewGroup }
            .filterIsInstance<FrameLayout>().firstOrNull() ?: return
        val box = Rect(0, 0, width, height)
        frame.offsetDescendantRectToMyCoords(this, box)
        val gap = dp(4)
        val room = if (leftSide) frame.width - box.right - gap else box.left - gap
        if (room <= 0 || frame.height == 0) return
        if (previewIndex != index || host == null) {
            bindPreview(index)
            previewIndex = index
        }
        if (host == null) {
            frame.addView(preview, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.LEFT))
            host = frame
        }
        preview.measure(MeasureSpec.makeMeasureSpec(minOf(room - dp(4), dp(320)).coerceAtLeast(1), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(frame.height, MeasureSpec.AT_MOST))
        val x = if (leftSide) box.right + gap else box.left - gap - preview.measuredWidth
        val top = (box.top + y - preview.measuredHeight / 2f).roundToInt()
            .coerceIn(0, (frame.height - preview.measuredHeight).coerceAtLeast(0))
        val lp = preview.layoutParams as FrameLayout.LayoutParams
        lp.width = preview.measuredWidth
        lp.height = preview.measuredHeight
        lp.leftMargin = x
        lp.topMargin = top
        preview.layoutParams = lp
        preview.layout(x, top, x + lp.width, top + lp.height)
    }

    fun dismissPreview(): Boolean {
        val wasOpen = host != null
        host?.removeView(preview)
        host = null
        previewIndex = -1
        if (pinned) { pinned = false; onPinned(false) }
        return wasOpen
    }

    private fun pin(y: Float) {
        pinned = true
        previewIndex = -1
        showPreview(selected, y)
        onPinned(true)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (count == 0) return false
        val y = event.y
        if (event.actionMasked == MotionEvent.ACTION_DOWN) scaledGesture = false
        scaleDetector.onTouchEvent(event)
        if (scaledGesture && event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = y
                moved = false
                previousPin = if (pinned) selected else -1
                dismissPreview()
                scrubbing = true
                parent.requestDisallowInterceptTouchEvent(true)
                go(indexAt(y))
                showPreview(selected, y)
            }
            MotionEvent.ACTION_MOVE -> if (scrubbing) {
                if (abs(y - downY) > ViewConfiguration.get(context).scaledTouchSlop) moved = true
                if (indexAt(y) != selected) go(indexAt(y))
                showPreview(selected, y)
            }
            MotionEvent.ACTION_UP -> if (scrubbing) {
                if (!scaledGesture && indexAt(y) != selected) go(indexAt(y))
                if (!scaledGesture && !moved && previousPin != selected) pin(y) else dismissPreview()
                scrubbing = false
                parent.requestDisallowInterceptTouchEvent(false)
                super.performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                dismissPreview()
                scrubbing = false
                parent.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        dismissPreview()
        scrubbing = false
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        if (count == 0) return false
        super.performClick()
        if (pinned) dismissPreview() else {
            go(selected)
            pin(trackTop + (selected - firstMark).toFloat() / (visibleCount - 1).coerceAtLeast(1) * trackHeight)
        }
        return true
    }

    private fun stepTo(index: Int) {
        dismissPreview()
        go(index)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (count > 1) when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { stepTo(selected - 1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { stepTo(selected + 1); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (count == 0) return
        val excerpt = excerptFor(selected)
        info.text = listOf(positionLabel(selected), excerpt.speakers, excerpt.title, excerpt.detail)
            .filter(String::isNotBlank).joinToString("\n")
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK,
            context.getString(if (pinned) R.string.rail_hide_excerpt else R.string.rail_show_excerpt)))
        if (count == 1) return
        info.className = android.widget.SeekBar::class.java.name
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 1f, count.toFloat(), selected + 1f)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (count < 2) return super.performAccessibilityAction(action, arguments)
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> stepTo(selected + 1)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> stepTo(selected - 1)
            android.R.id.accessibilityActionSetProgress -> stepTo((arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) ?: return false).roundToInt() - 1)
            else -> return super.performAccessibilityAction(action, arguments)
        }
        return true
    }
}
