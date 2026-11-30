package dev.koememo.phone.sessions.presentation

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import dev.koememo.phone.R
import dev.koememo.phone.presentation.dp
import dev.koememo.phone.sessions.infrastructure.SavedOverview

internal class RecordingOverviewPanel(context: Context, showDetailsHeading: Boolean = true) : LinearLayout(context) {
    private val body = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodyLarge)
        setLineSpacing(0f, 1.12f)
    }
    private val source = TextView(context).apply {
        setTextAppearance(MaterialR.style.TextAppearance_Material3_BodySmall)
        setTextColor(MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant))
        setPadding(0, dp(5), 0, 0)
    }
    init {
        orientation = VERTICAL
        visibility = GONE
        setPaddingRelative(dp(4), 0, dp(4), dp(12))
        addView(TextView(context).apply {
            setText(R.string.overview_heading)
            setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleMedium)
            setPadding(0, 0, 0, dp(5))
            isAccessibilityHeading = true
        })
        addView(body)
        addView(source)
        addView(View(context).apply {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setBackgroundColor(MaterialColors.getColor(this, MaterialR.attr.colorOutlineVariant))
        }, LayoutParams(-1, dp(1)).apply { topMargin = dp(12) })
        if (showDetailsHeading) addView(TextView(context).apply {
            setText(R.string.overview_recording_details)
            setTextAppearance(MaterialR.style.TextAppearance_Material3_TitleMedium)
            setPadding(0, dp(12), 0, 0)
            isAccessibilityHeading = true
        })
    }

    fun bind(saved: SavedOverview?) {
        visibility = if (saved == null) GONE else VISIBLE
        if (saved == null) return
        body.text = saved.value.summary
        val note = if (saved.sampled) R.string.overview_from_excerpts else R.string.overview_from_transcript
        source.text = context.getString(note) + "  ·  " + saved.value.keywords.joinToString(" · ")
    }
}
