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
import kotlin.math.max
import kotlin.math.min

internal object WatchUi {
    val Bg = Color.rgb(7, 11, 18)
    val Surface = Color.rgb(17, 25, 38)
    val SurfaceElevated = Color.rgb(24, 35, 52)
    val Border = Color.rgb(35, 51, 73)
    val Mint = Color.rgb(126, 226, 198)
    val MintSoft = Color.rgb(19, 49, 43)
    val MintText = Color.rgb(6, 33, 27)
    val TextPrimary = Color.rgb(241, 245, 249)
    val TextSecondary = Color.rgb(148, 163, 184)
    val TextMuted = Color.rgb(100, 116, 139)
    val Amber = Color.rgb(251, 191, 36)
    val AmberSoft = Color.rgb(56, 40, 12)
    val Coral = Color.rgb(248, 113, 113)
    val CoralSoft = Color.rgb(52, 22, 26)

    enum class ButtonTone { PRIMARY, SECONDARY, DANGER, ACTIVE_MINT }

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
        textSize = 13.5f
        isAllCaps = false
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minHeight = dp(context, 46)
        minimumHeight = dp(context, 46)
        stateListAnimator = null
        elevation = 0f
        setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
        applyButtonTone(this, tone)
        setOnClickListener { action() }
    }

    fun applyButtonTone(button: Button, tone: ButtonTone) {
        val ctx = button.context
        when (tone) {
            ButtonTone.PRIMARY -> {
                button.setTextColor(MintText)
                button.background = pillBackground(ctx, Mint)
            }
            ButtonTone.SECONDARY -> {
                button.setTextColor(TextPrimary)
                button.background = pillBackground(ctx, SurfaceElevated, Border)
            }
            ButtonTone.DANGER -> {
                button.setTextColor(Coral)
                button.background = pillBackground(ctx, CoralSoft, Color.rgb(92, 36, 42))
            }
            ButtonTone.ACTIVE_MINT -> {
                button.setTextColor(Mint)
                button.background = pillBackground(ctx, MintSoft, Mint)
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
        setTextColor(Mint)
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
            textSize = 11.5f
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
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WatchUi.Mint }
    private val rect = RectF()
    private var level = 0f

    fun updateDb(db: Double) {
        val clamped = ((db + 60.0) / 54.0).toFloat()
        val target = min(1f, max(0.04f, clamped))
        level = target
        fillPaint.color = when {
            db > -10.0 -> WatchUi.Coral
            db > -22.0 -> WatchUi.Amber
            else -> WatchUi.Mint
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
        val fillW = max(height.toFloat(), width * level)
        rect.set(0f, 0f, min(width.toFloat(), fillW), height.toFloat())
        canvas.drawRoundRect(rect, r, r, fillPaint)
    }
}
