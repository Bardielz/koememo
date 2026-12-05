package dev.koememo.phone.sessions.presentation

import android.content.Context
import android.content.res.ColorStateList
import android.text.TextUtils
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.sessions.domain.isPhoneSession
import java.time.format.DateTimeFormatter

/** The heading is part of its first row so list positions remain stable when returning from a session. */
internal class SessionListRow(context: Context) : LinearLayout(context) {
    private val day = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleSmall)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        setPaddingRelative(dp(16), dp(14), dp(16), dp(5))
        isAccessibilityHeading = true
    }
    private val title = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleMedium)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val detail = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_LabelMedium)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
    }
    private val summary = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyMedium)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPaddingRelative(0, dp(2), 0, dp(4))
    }
    private val origin = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        imageTintList = ColorStateList.valueOf(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
    }
    private val clockLabel = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_LabelMedium)
        fontFeatureSettings = "tnum"
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
    }
    private val target = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.TOP
        isScreenReaderFocusable = true
        minimumHeight = dp(52)
        setPaddingRelative(dp(12), dp(10), dp(12), dp(10))
        isFocusable = true
        addView(origin, LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) })
        val stack = resources.configuration.screenWidthDp / resources.configuration.fontScale < 320
        val text = LinearLayout(context).apply { orientation = VERTICAL }
        text.addView(LinearLayout(context).apply {
            orientation = if (stack) VERTICAL else HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title, if (stack) LayoutParams(-1, -2) else LayoutParams(0, -2, 1f))
            addView(clockLabel, LayoutParams(-2, -2).apply { if (!stack) marginStart = dp(12) })
        }, LayoutParams(-1, -2))
        text.addView(summary)
        text.addView(detail)
        addView(text, LayoutParams(0, -2, 1f))
        listOf(title, clockLabel, summary, detail).forEach { it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    }

    private val groupShape = GradientDrawable().apply {
        setColor(MaterialColors.getColor(this@SessionListRow, MaterialR.attr.colorSurfaceContainerLow))
    }
    private val rule = View(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setBackgroundColor(MaterialColors.getColor(this, MaterialR.attr.colorOutlineVariant))
    }

    init {
        val ripple = MaterialColors.getColor(this, android.R.attr.colorControlHighlight)
        target.background = RippleDrawable(ColorStateList.valueOf(ripple), groupShape, null)
        orientation = VERTICAL
        addView(day)
        addView(target, LayoutParams(-1, -2).apply { setMargins(dp(12), 0, dp(12), 0) })
        addView(rule, LayoutParams(-1, 1).apply { marginStart = dp(58); marginEnd = dp(24) })
    }

    fun bind(item: BrowserRow, dayLabel: String?, endsDay: Boolean, time: DateTimeFormatter, open: () -> Unit) {
        val top = if (dayLabel != null) dp(16).toFloat() else 0f
        val bottom = if (endsDay) dp(16).toFloat() else 0f
        groupShape.cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        rule.visibility = if (endsDay) GONE else VISIBLE
        day.text = dayLabel
        day.visibility = if (dayLabel == null) View.GONE else View.VISIBLE
        val clock = item.recordedAt?.let { start ->
            if (start.toLocalDate() == item.archiveDay) start.format(time)
            else start.format(java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.SHORT)
                .withLocale(resources.configuration.locales[0]))
        }
        title.text = item.customName ?: clock ?: item.title
        clockLabel.text = clock
        clockLabel.visibility = if (item.customName != null && clock != null) VISIBLE else GONE
        detail.text = item.subtitle
        origin.setImageResource(if (item.file.isPhoneSession()) R.drawable.ic_mic else R.drawable.ic_watch)
        summary.text = item.summary
        summary.visibility = if (item.summary == null) GONE else VISIBLE
        val nameAndDate = listOfNotNull(item.customName, item.title).distinct().joinToString(" · ")
        target.contentDescription = context.getString(R.string.session_row_description, nameAndDate,
            listOfNotNull(item.summary, item.subtitle).joinToString(" · "))
        target.setOnClickListener { open() }
    }
}
