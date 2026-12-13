package dev.koememo.phone.sessions.presentation

import dev.koememo.phone.presentation.colorStyle

import dev.koememo.phone.presentation.TaskStatusText
import dev.koememo.phone.transcription.presentation.TranscriptionLabel
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.presentation.roundedSurface
import java.time.format.DateTimeFormatter

/** The heading is part of its first row so list positions remain stable when returning from a session. */
internal class SessionListRow(context: Context) : LinearLayout(context) {
    private val grouped = context.colorStyle
    private val groupBody = LinearLayout(context)
    private val day = TextView(context).apply {
        setTextAppearance(R.style.KoeSection)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        setPaddingRelative(dp(20), dp(16), dp(20), dp(2))
        isAccessibilityHeading = true
    }
    private val title = TextView(context).apply {
        setTextAppearance(R.style.KoeTitle)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val detail = TextView(context).apply {
        setTextAppearance(R.style.KoeMeta)
        fontFeatureSettings = "tnum"
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
    }
    private var boundKey: String? = null
    private val taskStatus = TaskStatusText(context).apply {
        setTextAppearance(R.style.KoeMeta)
        visibility = GONE
        fontFeatureSettings = "tnum"
    }
    private val summary = TextView(context).apply {
        setTextAppearance(R.style.KoeBody)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        setPaddingRelative(0, dp(3), 0, dp(3))
    }
    private val play = ImageButton(context).apply {
        setImageResource(R.drawable.ic_play)
        imageTintList = ColorStateList.valueOf(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
        val fill = roundedSurface(MaterialR.attr.colorPrimaryContainer, 18)
        background = InsetDrawable(RippleDrawable(ColorStateList.valueOf(
            MaterialColors.getColor(this, android.R.attr.colorControlHighlight)), fill, null), dp(6))
        setPadding(0, 0, 0, 0)
    }
    private val target = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isScreenReaderFocusable = true
        minimumHeight = dp(68)
        setPaddingRelative(dp(10), dp(12), dp(4), dp(12))
        isFocusable = true
        val text = LinearLayout(context).apply { orientation = VERTICAL }
        text.addView(title)
        text.addView(summary)
        detail.setPaddingRelative(0, dp(2), 0, 0)
        text.addView(detail)
        text.addView(taskStatus)
        addView(text, LayoutParams(0, -2, 1f))
        listOf(title, summary, detail, taskStatus).forEach { it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    }

    private val rule = View(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setBackgroundColor(MaterialColors.getColor(this, MaterialR.attr.colorOutlineVariant))
    }

    init {
        val ripple = MaterialColors.getColor(this, android.R.attr.colorControlHighlight)
        target.background = RippleDrawable(ColorStateList.valueOf(ripple), null, roundedSurface(MaterialR.attr.colorSurface, 16))
        orientation = VERTICAL
        addView(day)
        addView(groupBody.apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(target, LayoutParams(0, -2, 1f))
            addView(play, LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(6) })
        }, LayoutParams(-1, -2).apply { setMargins(dp(10), 0, dp(10), 0) })
        addView(rule, LayoutParams(-1, 1).apply { marginStart = dp(20); marginEnd = dp(20) })
    }

    fun bind(item: BrowserRow, dayLabel: String?, endsDay: Boolean, time: DateTimeFormatter,
             task: TranscriptionLabel? = null, open: (play: Boolean) -> Unit) {
        if (boundKey != item.key) taskStatus.setMark(null)
        boundKey = item.key
        taskStatus.showStatus(task?.text, task?.mark)
        taskStatus.visibility = if (task == null) GONE else VISIBLE
        if (grouped) {
            val top = if (dayLabel != null) dp(22).toFloat() else 0f
            val bottom = if (endsDay) dp(22).toFloat() else 0f
            groupBody.background = roundedSurface(MaterialR.attr.colorSurfaceContainerLowest, 0).apply {
                cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
            }
        }
        rule.visibility = if (endsDay || grouped) GONE else VISIBLE
        day.text = dayLabel
        day.visibility = if (dayLabel == null) View.GONE else View.VISIBLE
        val clock = item.recordedAt?.let { start ->
            if (start.toLocalDate() == item.archiveDay) start.format(time)
            else start.format(java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.SHORT)
                .withLocale(resources.configuration.locales[0]))
        }
        title.text = item.customName ?: clock ?: item.title
        detail.text = if (item.customName != null && clock != null) {
            listOf(clock, item.subtitle).filter(String::isNotBlank).joinToString("  ·  ")
        } else item.subtitle
        summary.text = item.summary
        summary.visibility = if (item.summary == null) GONE else VISIBLE
        val nameAndDate = listOfNotNull(item.customName, item.title).distinct().joinToString(" · ")
        target.contentDescription = context.getString(R.string.session_row_description, nameAndDate,
            listOfNotNull(item.summary, item.subtitle, task?.text).joinToString(" · "))
        target.setOnClickListener { open(false) }
        play.visibility = if (item.hasAudio) VISIBLE else GONE
        play.contentDescription = context.getString(R.string.library_play, nameAndDate)
        play.setOnClickListener { if (item.hasAudio) open(true) }
    }
}
