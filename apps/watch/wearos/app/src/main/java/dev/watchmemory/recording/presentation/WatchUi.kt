package dev.watchmemory.recording.presentation

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

internal object WatchUi {
    val Bg = Color.BLACK
    val Surface = 0xFF1B1B23.toInt()
    val SurfaceElevated = 0xFF2B2C39.toInt()
    val Border = 0xFF41414E.toInt()
    val Accent = 0xFFC9C5FF.toInt()
    val AccentSoft = 0xFF333059.toInt()
    val AccentText = 0xFF252153.toInt()
    val TextPrimary = 0xFFF4F3FA.toInt()
    val TextSecondary = 0xFFC1C0CD.toInt()
    val TextMuted = 0xFF999AA9.toInt()
    val Amber = 0xFFFFCA7A.toInt()
    val AmberSoft = 0xFF452F15.toInt()
    val Coral = 0xFFFF9187.toInt()
    val CoralSoft = 0xFF482323.toInt()

    val Level = 0xFF91D7C1.toInt()

    enum class ButtonTone { RECORD, PRIMARY, SECONDARY, DANGER, ACCENT }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun pillBackground(context: Context, fill: Int, stroke: Int? = null, radiusDp: Int = 24): RippleDrawable {
        val shape = GradientDrawable().apply {
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(dp(context, 1), stroke)
        }
        val rippleColor = ColorStateList.valueOf(Color.argb(48, 255, 255, 255))
        return RippleDrawable(rippleColor, shape, null)
    }

    fun cardBackground(context: Context, fill: Int = Surface, stroke: Int = Border, radiusDp: Int = 18): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(fill)
            setStroke(dp(context, 1), stroke)
        }

    fun button(
        context: Context,
        text: String,
        tone: ButtonTone = ButtonTone.SECONDARY,
        action: () -> Unit
    ): Button = Button(context).apply {
        this.text = text
        textSize = 14f
        letterSpacing = 0f
        isAllCaps = false
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minHeight = dp(context, 48)
        minimumHeight = dp(context, 48)
        stateListAnimator = null
        elevation = 0f
        setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
        applyButtonTone(this, tone)
        setOnClickListener { action() }
    }

    fun applyButtonTone(button: Button, tone: ButtonTone) {
        val ctx = button.context
        when (tone) {
            ButtonTone.RECORD -> {
                button.setTextColor(0xFF490F0D.toInt())
                button.background = pillBackground(ctx, Coral)
            }
            ButtonTone.PRIMARY -> {
                button.setTextColor(AccentText)
                button.background = pillBackground(ctx, Accent)
            }
            ButtonTone.SECONDARY -> {
                button.setTextColor(TextPrimary)
                button.background = pillBackground(ctx, SurfaceElevated, Border)
            }
            ButtonTone.DANGER -> {
                button.setTextColor(Coral)
                button.background = pillBackground(ctx, CoralSoft, 0xFF793B38.toInt())
            }
            ButtonTone.ACCENT -> {
                button.setTextColor(Accent)
                button.background = pillBackground(ctx, AccentSoft, Accent)
            }
        }
    }

    fun card(context: Context, fill: Int = Surface, stroke: Int = Border): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground(context, fill, stroke)
            val pad = dp(context, 12)
            setPadding(pad, pad, pad, pad)
        }

    fun sectionTitle(context: Context, text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 12f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(Accent)
        setPadding(dp(context, 4), dp(context, 10), dp(context, 4), dp(context, 4))
    }

    fun caption(context: Context, text: String, centered: Boolean = false): TextView = TextView(context).apply {
        this.text = text
        textSize = 11f
        setTextColor(TextSecondary)
        setLineSpacing(0f, 1.25f)
        if (centered) gravity = Gravity.CENTER
    }

    fun statusBadge(context: Context, text: String, textColor: Int, bgColor: Int, strokeColor: Int? = null): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4))
            background = GradientDrawable().apply {
                cornerRadius = dp(context, 12).toFloat()
                setColor(bgColor)
                if (strokeColor != null) setStroke(dp(context, 1), strokeColor)
            }
        }
}

/** Lightweight horizontal dBFS level meter for live microphone feedback. */
internal class LevelMeterView(context: Context) : View(context) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WatchUi.SurfaceElevated }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WatchUi.Level }
    private val rect = RectF()
    private var level = 0f

    fun updateDb(db: Double) {
        level = ((db + 60.0) / 54.0).toFloat().coerceIn(0f, 1f)
        fillPaint.color = when {
            db > -10.0 -> WatchUi.Coral
            db > -22.0 -> WatchUi.Amber
            else -> WatchUi.Level
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = WatchUi.dp(context, 8)
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(desiredH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = height / 2f
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, r, r, trackPaint)
        if (level <= 0f) return
        rect.set(0f, 0f, width * level, height.toFloat())
        canvas.drawRoundRect(rect, r, r, fillPaint)
    }
}
