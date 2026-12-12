package dev.koememo.phone.sessions.presentation

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.RadioGroup
import dev.koememo.phone.presentation.SWITCH_MILLIS
import dev.koememo.phone.presentation.canAnimateSwitch
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.roundedSurface
import dev.koememo.phone.presentation.switchCurve
import kotlin.math.abs
import kotlin.math.roundToInt

/** A single underline follows taps, keyboard selection and drags across the source labels. */
internal class SourceTabs(context: Context) : RadioGroup(context) {
    private val line = roundedSurface(androidx.appcompat.R.attr.colorPrimary, 2)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var dragging = false
    private var position = Float.NaN
    private var motion: ValueAnimator? = null
    private val View.center get() = (left + right) / 2f

    fun moveIndicator() {
        motion?.cancel()
        val target = findViewById<View>(checkedRadioButtonId)?.center ?: return
        if (!canAnimateSwitch() || position.isNaN() || position == target) {
            position = target
            invalidate()
            return
        }
        motion = ValueAnimator.ofFloat(position, target).apply {
            duration = SWITCH_MILLIS
            interpolator = switchCurve
            addUpdateListener { position = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed || position.isNaN()) {
            motion?.cancel()
            position = findViewById<View>(checkedRadioButtonId)?.center ?: Float.NaN
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (position.isNaN()) return
        val x = position.roundToInt()
        line.setBounds(x - dp(14), height - dp(7), x + dp(14), height - dp(4))
        line.draw(canvas)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val distance = abs(event.x - startX)
                if (distance > slop && distance > abs(event.y - startY)) {
                    motion?.cancel()
                    dragging = true
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                position = event.x.coerceIn(dp(14).toFloat(), (width - dp(14)).coerceAtLeast(dp(14)).toFloat())
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                val target = (0 until childCount).map(::getChildAt).minByOrNull { abs(it.center - event.x) }
                if (event.actionMasked == MotionEvent.ACTION_UP && target != null && target.id != checkedRadioButtonId) {
                    target.performClick()
                } else moveIndicator()
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        position = Float.NaN
        dragging = false
        super.onDetachedFromWindow()
    }
}
