package dev.koememo.phone.presentation

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.SystemClock
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors

/** One accessible text label. The decorative mark shares its visibility and layout direction. */
internal class TaskStatusText(context: Context) : AppCompatTextView(context) {
    private var baseColors: ColorStateList? = null
    private var indicator: Indicator? = null
    val taskMark get() = indicator?.motion?.mark

    fun showStatus(value: CharSequence?, mark: TaskMark? = null) {
        if (text != value) text = value
        setMark(mark.takeUnless { value.isNullOrBlank() })
    }

    fun setMark(mark: TaskMark?) {
        if (mark == taskMark) return
        if (mark == null) {
            indicator = null
            setCompoundDrawablesRelative(null, null, null, null)
            baseColors?.let { setTextColor(it) }
            baseColors = null
            return
        }
        val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
        val ink = when (mark) {
            TaskMark.PAUSED -> ColorUtils.blendARGB(primary, MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant), .6f)
            TaskMark.INTERRUPTED -> ColorUtils.blendARGB(primary, MaterialColors.getColor(this, MaterialR.attr.colorOnSurface), .22f)
            else -> primary
        }
        val glyph = indicator ?: Indicator().also {
            indicator = it
            it.setBounds(0, 0, dp(20), dp(20))
            compoundDrawablePadding = dp(6)
            setCompoundDrawablesRelative(it, null, null, null)
        }
        if (baseColors == null) baseColors = textColors
        setTextColor(ink)
        glyph.change(mark, ink)
        invalidate()
    }

    private inner class Indicator : Drawable() {
        val motion = TaskMotion()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var oldColor = 0
        private var newColor = 0
        private var changedAt = 0L

        fun change(mark: TaskMark, ink: Int) {
            changedAt = SystemClock.uptimeMillis()
            oldColor = if (motion.mark == null) ink else paint.color
            paint.color = oldColor
            newColor = ink
            // First bind can precede layout. Respect motion preferences at draw time.
            motion.change(mark, changedAt, animate = true)
        }

        override fun draw(canvas: Canvas) {
            val now = SystemClock.uptimeMillis()
            val animate = canAnimateSwitch() && windowVisibility == VISIBLE
            if (!animate) motion.settle()
            val again = animate && motion.frame(now)
            val fade = if (again) ((now - changedAt) / 180f).coerceIn(0f, 1f) else 1f
            paint.color = if (fade < 1f) ColorUtils.blendARGB(oldColor, newColor, fade) else newColor
            val save = canvas.save()
            canvas.translate(bounds.exactCenterX(), bounds.exactCenterY())
            canvas.scale(bounds.width() / 20f, bounds.height() / 20f)
            for (dot in motion.dots) {
                if (dot.diameter < .025f) continue
                val radius = dot.diameter / 2
                val half = dot.length / 2 + radius
                val local = canvas.save()
                canvas.translate(dot.x, dot.y)
                canvas.rotate(dot.angle)
                canvas.drawRoundRect(-radius, -half, radius, half, radius, radius, paint)
                canvas.restoreToCount(local)
            }
            canvas.restoreToCount(save)
            // No background clock, delayed Runnable or per-row animator.
            if (again) postInvalidateOnAnimation()
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
        @Deprecated("Deprecated in Android")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
