package dev.koememo.phone.transcription.presentation

import dev.koememo.phone.presentation.colorStyle
import dev.koememo.phone.presentation.look
import dev.koememo.phone.presentation.styleSheet

import dev.koememo.phone.transcription.domain.CaptionStatus
import dev.koememo.phone.presentation.TaskMark
import dev.koememo.phone.presentation.TaskStatusText
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.NestedScrollView
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.transcription.domain.LiveCaption
import kotlin.math.abs

/** The same recording controls travel with the captions when the user expands the dock. */
internal class LiveRecordingDock(context: Context) : MaterialCardView(context) {
    val controls = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
    }
    private val captions = LiveCaptionViewport(context)
    private val grip = View(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        background = GradientDrawable().apply {
            cornerRadius = dp(2).toFloat()
            setColor(MaterialColors.getColor(this@LiveRecordingDock, MaterialR.attr.colorOnSurfaceVariant))
        }
        alpha = 0.65f
        visibility = GONE
    }
    val expandButton = ImageButton(context).apply {
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
        setBackgroundResource(ripple.resourceId)
        setImageResource(R.drawable.ic_expand_captions)
        imageTintList = ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        contentDescription = context.getString(R.string.live_expand)
        setOnClickListener { if (expanded) collapse() else expand() }
        visibility = GONE
    }
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(controls)
        addView(captions)
        addView(captions.returnToLive)
    }
    private var sheet: BottomSheetDialog? = null
    val expanded get() = sheet != null
    private var recording = false
    private var caption = LiveCaption()
    private var downX = 0f
    private var downY = 0f
    private var gestureCancelled = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        radius = dp(if (context.colorStyle) 32 else 30).toFloat()
        cardElevation = dp(2).toFloat()
        outlineAmbientShadowColor = context.getColor(R.color.koe_shadow)
        outlineSpotShadowColor = outlineAmbientShadowColor
        strokeWidth = if (context.colorStyle) 0 else dp(1)
        strokeColor = ColorUtils.setAlphaComponent(MaterialColors.getColor(this, MaterialR.attr.colorOutlineVariant), 120)
        setCardBackgroundColor(ColorUtils.setAlphaComponent(MaterialColors.getColor(this, if (context.colorStyle) MaterialR.attr.colorSurfaceContainerLowest else MaterialR.attr.colorSurfaceContainerHigh), 238))
        controls.addView(grip, LinearLayout.LayoutParams(dp(32), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(4)
        })
        addView(content)
    }

    fun recordingState(enabled: Boolean, active: Boolean) {
        expandButton.visibility = if (enabled && active) VISIBLE else GONE
        val finished = recording && !active
        recording = active
        if (!enabled || finished) collapse()
        render()
    }

    fun update(value: LiveCaption) {
        caption = value
        render()
    }

    private fun render() {
        grip.visibility = if (recording && expandButton.visibility == VISIBLE &&
            (caption.last != null || caption.draft.isNotBlank())) VISIBLE else GONE
        val words = when {
            recording && expandButton.visibility == VISIBLE -> caption.label(context, expanded)
            expanded -> context.getString(R.string.live_ready_hint)
            else -> ""
        }
        val line = caption.last
        val speaking = expanded && recording && expandButton.visibility == VISIBLE && caption.notice == null
        val draft = caption.draft
        val active = if (speaking) draft.ifEmpty { line?.label(context).orEmpty() } else ""
        val start = if (draft.isEmpty()) line?.start else line?.end ?: 0L
        captions.display(words, expanded, if (active.isEmpty()) 0 else words.length - active.length,
            if (speaking) start else null, when {
                !recording || words.isEmpty() -> null
                caption.notice == CaptionStatus.LOADING -> TaskMark.PREPARING
                caption.notice == CaptionStatus.FAILED -> TaskMark.INTERRUPTED
                caption.notice == null && draft.isNotBlank() && !expanded -> TaskMark.TRANSCRIBING
                else -> null
            })
    }

    private fun upward(event: MotionEvent): Boolean {
        val distance = downY - event.y
        return !gestureCancelled && expandButton.visibility == VISIBLE &&
            distance > slop * 2 && distance > 1.4f * abs(event.x - downX)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                gestureCancelled = false
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> gestureCancelled = true
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(event.x - downX)
                if (dx > slop && dx > abs(event.y - downY)) gestureCancelled = true
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        return (event.actionMasked == MotionEvent.ACTION_MOVE && upward(event)) || super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (expandButton.visibility != VISIBLE) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && upward(event)) expand()
        return true
    }

    fun expand() {
        if (expanded || expandButton.visibility != VISIBLE || !isAttachedToWindow) return
        val dialog = BottomSheetDialog(context)
        dialog.styleSheet(context)
        val animate = !context.look.reduced && ValueAnimator.areAnimatorsEnabled()
        if (!animate) dialog.window?.setWindowAnimations(R.style.LiveSheetNoMotion)
        val restoreFocus = expandButton.isFocused
        sheet = dialog
        removeView(content)
        dialog.setContentView(content)
        content.accessibilityPaneTitle = context.getString(R.string.live_sheet_title)
        if (animate) expandButton.animate().rotation(180f).setDuration(180).start()
        else expandButton.rotation = 180f
        expandButton.contentDescription = context.getString(R.string.live_collapse)
        dialog.setOnDismissListener {
            content.accessibilityPaneTitle = null
            (content.parent as? android.view.ViewGroup)?.removeView(content)
            addView(content)
            sheet = null
            expandButton.animate().cancel()
            expandButton.rotation = 0f
            expandButton.contentDescription = context.getString(R.string.live_expand)
            if (restoreFocus && expandButton.visibility == VISIBLE) expandButton.requestFocus()
            render()
        }
        render()
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    fun collapse() { sheet?.dismiss() }
}

/** Measure the whole text, then scroll the viewport after Android has laid out the new lines. */
internal class LiveCaptionViewport(context: Context) : NestedScrollView(context) {
    private val words = TaskStatusText(context).apply {
        setTextAppearance(R.style.KoeSummary)
        setPaddingRelative(dp(16), 0, dp(16), dp(6))
    }
    val returnToLive = com.google.android.material.button.MaterialButton(context, null,
        androidx.appcompat.R.attr.borderlessButtonStyle).apply {
        setText(R.string.live_return_to_latest)
        visibility = GONE
        setOnClickListener {
            follow = true
            visibility = GONE
            stopSlide()
            shown = null
            showLatest()
            requestLayout()
        }
    }
    private var expanded = false
    private var follow = true
    private data class Passage(val text: String, val activeStart: Int, val sentence: Long?, val mark: TaskMark? = null)
    private var latest = Passage("", 0, null)
    private var shown: Passage? = null
    private var slideOnLayout = false
    private val earlierColor = MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant)

    init { addView(words) }

    fun display(text: String, showExpanded: Boolean, activeStart: Int, sentence: Long?, mark: TaskMark? = null) {
        latest = Passage(text, activeStart, sentence, mark)
        if (expanded != showExpanded) {
            follow = true
            returnToLive.visibility = GONE
            expanded = showExpanded
            shown = null
            stopSlide()
            words.setMark(null)
            words.setTextAppearance(if (expanded) R.style.KoeLive
                else R.style.KoeSummary)
            words.setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurface))
            requestLayout()
        }
        visibility = if (text.isEmpty()) GONE else VISIBLE
        if (!expanded || follow || text.isEmpty()) showLatest()
    }

    private fun showLatest() {
        if (shown == latest) return
        // Animate a committed sentence or forward draft wrap once. Revisions, history jumps
        // and layout-only changes should never replay the transition.
        val previous = shown
        slideOnLayout = expanded && follow && latest.sentence != null && previous?.sentence != null &&
            (latest.sentence!! > previous.sentence ||
                latest.sentence == previous.sentence && latest.text.startsWith(previous.text))
        words.text = if (latest.activeStart == 0) latest.text else SpannableString(latest.text).apply {
            setSpan(ForegroundColorSpan(earlierColor), 0, latest.activeStart, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        words.setMark(latest.mark)
        shown = latest
    }

    private fun stopSlide() {
        slideOnLayout = false
        words.animate().cancel()
        words.translationY = 0f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cap = if (expanded) resources.displayMetrics.heightPixels / 2 else words.lineHeight * 2 + dp(6)
        val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) cap
            else minOf(cap, MeasureSpec.getSize(heightMeasureSpec))
        // Keep the current line near the middle of the lyrics-style reading area.
        val below = if (expanded) height * 2 / 5 else dp(6)
        val above = if (expanded) (height - below - words.lineHeight).coerceAtLeast(0) else 0
        if (words.paddingTop != above || words.paddingBottom != below)
            words.setPaddingRelative(dp(16), above, dp(16), below)
        val mode = if (expanded) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, mode))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val pin = !expanded || follow
        val oldScroll = scrollY
        super.onLayout(changed, l, t, r, b)
        if (pin) scrollTo(0, words.height)
        if (slideOnLayout) {
            slideOnLayout = false
            val distance = scrollY - oldScroll
            if (pin && distance in 1..(words.lineHeight + 1) && !context.look.reduced && ValueAnimator.areAnimatorsEnabled() &&
                !context.getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled) {
                words.translationY = minOf(distance, words.lineHeight).toFloat()
                words.animate().translationY(0f).setDuration(180).start()
            }
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        follow = !canScrollVertically(1)
        returnToLive.visibility = if (expanded && !follow) VISIBLE else GONE
        if (expanded && follow && shown != latest) post { if (follow) showLatest() }
    }

    // In the dock an upward drag belongs to the sheet, including drags starting on text.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) stopSlide()
        return expanded && super.dispatchTouchEvent(event)
    }
}
