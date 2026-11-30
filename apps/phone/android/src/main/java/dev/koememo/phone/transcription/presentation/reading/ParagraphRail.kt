package dev.koememo.phone.transcription.presentation.reading

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.roundedSurface
import kotlin.math.roundToInt

/** A touch target wider than the visible marks. Every filtered paragraph remains reachable. */
internal class ParagraphRail(context: Context, private val jump: (Int) -> Unit) : View(context) {
    /** The first line may identify the time and speaker, followed by the displayed wording. */
    var previewText: (Int) -> String = { "" }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val activeInk = MaterialColors.getColor(this, MaterialR.attr.colorOnSurface)
    private val secondary = MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant)
    private val inactive = MaterialColors.getColor(this, MaterialR.attr.colorOutline)
    private val preview by lazy {
        TextView(context).apply {
            setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyMedium)
            setTextColor(activeInk)
            setPaddingRelative(dp(12), dp(7), dp(12), dp(7))
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            background = roundedSurface(MaterialR.attr.colorSurfaceContainerHigh, 12).apply {
                setStroke(dp(1), MaterialColors.getColor(this@ParagraphRail, MaterialR.attr.colorOutlineVariant))
            }
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }
    private var overlayHost: ViewGroup? = null
    private var scrubbing = false
    private var previewIndex = -1
    private var count = 0
    private var selected = 0
    private val usableHeight get() = (height - 2 * minOf(dp(12), height / 3)).coerceAtLeast(1)
    private val markCount get() = minOf(count, 1 + usableHeight / dp(12).coerceAtLeast(1)).coerceAtLeast(1)
    private val trackHeight get() = minOf(usableHeight.toFloat(), (markCount - 1) * dp(20).toFloat())
    private val trackTop get() = (height - trackHeight) / 2f
    init {
        visibility = GONE
        isFocusable = true
        isClickable = true
        contentDescription = context.getString(R.string.paragraph_rail)
    }

    fun update(size: Int, current: Int) {
        // ListView can bottom-align several final rows while the finger selects one of them.
        if (scrubbing && size == count) return
        if (scrubbing) endScrub()
        val index = current.coerceIn(0, (size - 1).coerceAtLeast(0))
        if (count == size && selected == index) return
        count = size
        selected = index
        visibility = if (size > 1) VISIBLE else GONE
        updateDescription()
        invalidate()
    }
    private fun updateDescription() {
        stateDescription = if (count == 0) null else context.getString(R.string.paragraph_position, selected + 1, count)
    }
    private fun go(index: Int) {
        val target = index.coerceIn(0, count - 1)
        selected = target
        updateDescription()
        invalidate()
        jump(target)
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (count < 2) return
        val marks = markCount
        val active = (selected.toFloat() * (marks - 1) / (count - 1)).roundToInt()
        val top = trackTop
        val step = trackHeight / (marks - 1).coerceAtLeast(1)
        val center = width / 2f
        for (i in 0 until marks) {
            ink.color = if (i == active) activeInk else inactive
            ink.strokeWidth = dp(if (i == active) 3 else 2).toFloat()
            val y = top + i * step
            val half = dp(if (i == active) 7 else 4)
            canvas.drawLine(center - half, y, center + half, y, ink)
        }
    }

    private fun scrub(y: Float) {
        val fraction = ((y - trackTop) / trackHeight.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val index = (fraction * (count - 1)).roundToInt()
        val host = parent as? ViewGroup ?: return
        val leftSide = left < host.width - right
        val gap = dp(4)
        val room = if (leftSide) host.width - right - gap else left - gap
        if (index != previewIndex) {
            go(index)
            previewIndex = index
            if (room <= 0 || host.height <= 0) return
            val excerpt = previewText(index).ifBlank { stateDescription.toString() }
            val styled = SpannableStringBuilder(excerpt)
            val headerEnd = excerpt.indexOf('\n')
            if (headerEnd > 0) {
                styled.setSpan(RelativeSizeSpan(0.9f), 0, headerEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                styled.setSpan(ForegroundColorSpan(secondary), 0, headerEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            preview.text = styled
            preview.measure(MeasureSpec.makeMeasureSpec(minOf(dp(264), room), MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(host.height, MeasureSpec.AT_MOST))
            if (overlayHost == null) {
                host.overlay.add(preview)
                overlayHost = host
            }
        }
        if (overlayHost == null) return
        val x = if (leftSide) right + gap else left - gap - preview.measuredWidth
        val top = (this.top + y - preview.measuredHeight / 2f).roundToInt()
            .coerceIn(0, (host.height - preview.measuredHeight).coerceAtLeast(0))
        preview.layout(x, top, x + preview.measuredWidth, top + preview.measuredHeight)
    }
    private fun endScrub() {
        overlayHost?.overlay?.remove(preview)
        overlayHost = null
        previewIndex = -1
        scrubbing = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (count < 2) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scrubbing = true
                parent.requestDisallowInterceptTouchEvent(true)
                scrub(event.y)
            }
            MotionEvent.ACTION_MOVE -> if (scrubbing) scrub(event.y)
            MotionEvent.ACTION_UP -> if (scrubbing) {
                scrub(event.y)
                endScrub()
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> endScrub()
        }
        return true
    }
    override fun onDetachedFromWindow() {
        if (scrubbing) endScrub()
        super.onDetachedFromWindow()
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (count > 1) when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { go(selected - 1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { go(selected + 1); return true }
        }
        return super.onKeyDown(keyCode, event)
    }
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (count < 2) return
        info.className = android.widget.SeekBar::class.java.name
        info.text = previewText(selected).ifBlank { null }
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 1f, count.toFloat(), selected + 1f)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }
    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (count < 2) return super.performAccessibilityAction(action, arguments)
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> go(selected + 1)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> go(selected - 1)
            android.R.id.accessibilityActionSetProgress -> go((arguments?.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) ?: return false).roundToInt() - 1)
            else -> return super.performAccessibilityAction(action, arguments)
        }
        return true
    }
}
