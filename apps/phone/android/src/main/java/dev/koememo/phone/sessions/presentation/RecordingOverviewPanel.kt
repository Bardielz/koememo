package dev.koememo.phone.sessions.presentation

import dev.koememo.phone.presentation.TaskMark
import dev.koememo.phone.presentation.TaskStatusText
import dev.koememo.phone.presentation.SWITCH_MILLIS
import dev.koememo.phone.presentation.canAnimateSwitch
import dev.koememo.phone.presentation.switchCurve
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.sessions.infrastructure.SavedOverview

internal class RecordingOverviewPanel(context: Context) : LinearLayout(context) {
    private val heading = LinearLayout(context)
    private val body = TextView(context).apply {
        setTextAppearance(R.style.KoeSummary)
        setLineSpacing(0f, 1.12f)
        ellipsize = TextUtils.TruncateAt.END
        maxLines = 3
    }
    private val keywords = TextView(context).apply {
        setTextAppearance(R.style.KoeBody)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        setPaddingRelative(0, dp(8), 0, 0)
    }
    private val source = TaskStatusText(context).apply {
        setTextAppearance(R.style.KoeMeta)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        setPaddingRelative(dp(6), 0, 0, 0)
    }
    private val toggle = ImageButton(context, null, android.R.attr.borderlessButtonStyle).apply {
        setImageResource(R.drawable.ic_expand_captions)
        setOnClickListener { expand(body.maxLines == 3, animate = true) }
        visibility = GONE
    }

    private fun expand(expanded: Boolean, animate: Boolean = false) {
        body.maxLines = if (expanded) Int.MAX_VALUE else 3
        toggle.animate().cancel()
        val angle = if (expanded) 0f else 180f
        if (animate && toggle.canAnimateSwitch()) {
            toggle.animate().rotation(angle).setDuration(SWITCH_MILLIS).setInterpolator(switchCurve).start()
        } else toggle.rotation = angle
        toggle.contentDescription = context.getString(if (expanded) R.string.overview_collapse else R.string.overview_expand)
    }

    init {
        orientation = VERTICAL
        visibility = GONE
        setPaddingRelative(dp(20), 0, dp(20), dp(12))
        addView(heading.apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            addView(TextView(context).apply {
                setText(R.string.overview_heading)
                setTextAppearance(R.style.KoeTitle)
                isAccessibilityHeading = true
            }, LayoutParams(0, -2, 1f))
            if (resources.configuration.screenWidthDp / resources.configuration.fontScale >= 360) {
                addView(source, LayoutParams(-2, -2))
                source.maxWidth = resources.displayMetrics.widthPixels / 2
            }
            addView(toggle, LayoutParams(dp(48), dp(48)))
        })
        body.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val layout = body.layout ?: return@addOnLayoutChangeListener
            val overflow = layout.lineCount > 3 || (layout.lineCount > 0 && layout.getEllipsisCount(layout.lineCount - 1) > 0)
            toggle.visibility = if (overflow) VISIBLE else GONE
        }
        addView(body)
        addView(keywords)
        if (source.parent == null) addView(source)
    }

    fun bind(saved: SavedOverview?) {
        val tags = saved?.value?.keywords.orEmpty().filter(String::isNotBlank)
        val hasSummary = !saved?.value?.summary.isNullOrBlank()
        visibility = if (hasSummary || tags.isNotEmpty()) VISIBLE else GONE
        if (saved == null) return
        heading.visibility = if (hasSummary) VISIBLE else GONE
        body.visibility = heading.visibility
        if (body.text.toString() != saved.value.summary) {
            expand(false)
            body.text = saved.value.summary
        }
        val note = if (saved.sampled) R.string.overview_from_excerpts else R.string.overview_from_transcript
        keywords.text = tags.joinToString("   ·   ")
        keywords.visibility = if (keywords.text.isEmpty()) GONE else VISIBLE
        source.visibility = heading.visibility
        source.showStatus(context.getString(note), TaskMark.COMPLETE)
    }
}
