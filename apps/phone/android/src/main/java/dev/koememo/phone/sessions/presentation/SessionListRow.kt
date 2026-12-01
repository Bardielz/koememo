package dev.koememo.phone.sessions.presentation

import android.content.Context
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import java.time.format.DateTimeFormatter

/** The heading is part of its first row so list positions remain stable when returning from a session. */
internal class SessionListRow(context: Context) : LinearLayout(context) {
    private val day = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleSmall)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        setPaddingRelative(dp(16), dp(16), dp(16), dp(2))
        isAccessibilityHeading = true
    }
    private val title = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleMedium)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val detail = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyMedium)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
    }
    private val clockLabel = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyMedium)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
    }
    private val target = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        isScreenReaderFocusable = true
        minimumHeight = dp(68)
        setPaddingRelative(dp(16), dp(6), dp(16), dp(6))
        isFocusable = true
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        setBackgroundResource(ripple.resourceId)
        val stack = resources.configuration.screenWidthDp / resources.configuration.fontScale < 320
        addView(LinearLayout(context).apply {
            orientation = if (stack) VERTICAL else HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title, if (stack) LayoutParams(-1, -2) else LayoutParams(0, -2, 1f))
            addView(clockLabel, LayoutParams(-2, -2).apply { if (!stack) marginStart = dp(12) })
        }, LayoutParams(-1, -2))
        addView(detail)
        listOf(title, clockLabel, detail).forEach { it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    }

    init {
        orientation = VERTICAL
        addView(day)
        addView(target)
        addView(View(context).apply {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setBackgroundColor(MaterialColors.getColor(this, MaterialR.attr.colorOutlineVariant))
            alpha = 0.5f
        }, LayoutParams(-1, dp(1)).apply { marginStart = dp(16); marginEnd = dp(16) })
    }

    fun bind(item: BrowserRow, dayLabel: String?, time: DateTimeFormatter, open: () -> Unit) {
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
        val nameAndDate = listOfNotNull(item.customName, item.title).distinct().joinToString(" · ")
        target.contentDescription = context.getString(R.string.session_row_description, nameAndDate, item.subtitle)
        target.setOnClickListener { open() }
    }
}
